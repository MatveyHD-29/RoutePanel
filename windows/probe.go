package main

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"
)

var logConnectionID = regexp.MustCompile(`\[(\d+) [^\]]+\]`)
var matchedRoute = regexp.MustCompile(`router: match\[\d+\] (.+) => route\(([^,)]+)(?:,[^)]*)?\)`)
var outboundRoute = regexp.MustCompile(`outbound/[^\[]+\[([^\]]+)\]: outbound`)

func (e *engine) running() bool {
	select {
	case <-e.done:
		return false
	default:
		return true
	}
}

func (e *engine) probe(ctx context.Context, address string) (object, error) {
	if !strings.Contains(address, "://") {
		address = "https://" + strings.TrimSpace(address)
	}
	target, err := safeRemoteURL(address)
	if err != nil {
		return nil, err
	}
	proxy := &url.URL{Scheme: "http", Host: fmt.Sprintf("127.0.0.1:%d", e.port)}
	var dialer net.Dialer
	localAddr := make(chan string, 1)
	transport := &http.Transport{
		Proxy: http.ProxyURL(proxy),
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			conn, err := dialer.DialContext(ctx, network, addr)
			if err == nil {
				select {
				case localAddr <- conn.LocalAddr().String():
				default:
				}
			}
			return conn, err
		},
		DisableKeepAlives: true,
	}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: 20 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target.String(), nil)
	if err != nil {
		return nil, fmt.Errorf("Не удалось разобрать адрес")
	}
	start := time.Now()
	resp, err := client.Do(req)
	result := object{"host": target.Hostname(), "ms": time.Since(start).Milliseconds()}
	if err == nil {
		resp.Body.Close()
		result["code"] = resp.StatusCode
	} else {
		result["error"] = "Ответ не получен"
	}
	select {
	case address := <-localAddr:
		if e.frontend != nil {
			address = e.frontend.sourceAddress(address)
		}
		rule, tag, outbound := probeRoute(e.snapshot(), address)
		for _, agent := range e.agents {
			rule = strings.ReplaceAll(rule, "auth_user="+agent.user, "USER-AGENT")
		}
		if rule != "" {
			result["rule"] = rule
		}
		if label := e.routeLabels[tag]; label != "" {
			tag = label
		}
		if tag != "" {
			result["route"] = tag
		}
		if label := e.routeLabels[outbound]; label != "" && label != tag {
			result["server"] = label
		}
	default:
	}
	return result, nil
}

func probeRoute(logs []string, address string) (rule, tag, outbound string) {
	if address == "" {
		return "", "", ""
	}
	id := ""
	accepted := "inbound connection from " + address
	for _, line := range logs {
		match := logConnectionID.FindStringSubmatch(line)
		if len(match) != 2 {
			continue
		}
		if strings.HasSuffix(line, accepted) {
			id = match[1]
		}
		if id == "" || match[1] != id {
			continue
		}
		if match := matchedRoute.FindStringSubmatch(line); len(match) == 3 {
			rule, tag = match[1], match[2]
		} else if outbound == "" {
			if match := outboundRoute.FindStringSubmatch(line); len(match) == 2 {
				outbound = match[1]
			}
		}
	}
	if tag == "" {
		tag = outbound
	}
	return rule, tag, outbound
}
