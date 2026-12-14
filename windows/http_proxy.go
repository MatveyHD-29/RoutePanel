package main

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

var copyBufPool = sync.Pool{
	New: func() any {
		buf := make([]byte, 128*1024)
		return &buf
	},
}

type proxyFrontend struct {
	net.Listener
	ready      chan net.Conn
	done       chan struct{}
	backend    string
	agentProxy string
	secret     string
	rules      httpRules
	server     http.Server
	transport  *http.Transport
	mu         sync.Mutex
	upstream   map[string]string
}

func startProxyFrontend(socket net.Listener, backend, agentPort int, secret string, rules httpRules) *proxyFrontend {
	p := &proxyFrontend{
		Listener: socket, ready: make(chan net.Conn), done: make(chan struct{}),
		backend: loopback(backend), agentProxy: loopback(agentPort), secret: secret,
		rules: rules, upstream: make(map[string]string),
	}
	dialer := &net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}
	p.transport = &http.Transport{
		Proxy: func(r *http.Request) (*url.URL, error) {
			if user := p.rules.agentFor(r.UserAgent()); user != "" {
				return &url.URL{Scheme: "http", Host: p.agentProxy, User: url.UserPassword(user, p.secret)}, nil
			}
			return &url.URL{Scheme: "http", Host: p.backend}, nil
		},
		DisableCompression:    true,
		MaxIdleConns:          128,
		MaxIdleConnsPerHost:   64,
		IdleConnTimeout:       60 * time.Second,
		ResponseHeaderTimeout: 45 * time.Second,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			conn, err := dialer.DialContext(ctx, network, addr)
			if err == nil {
				if tcp, ok := conn.(*net.TCPConn); ok {
					_ = tcp.SetNoDelay(true)
				}
			}
			return conn, err
		},
	}
	p.server = http.Server{Handler: http.HandlerFunc(p.serveHTTP), ReadHeaderTimeout: 5 * time.Second, IdleTimeout: 60 * time.Second}
	go p.receive()
	go func() { _ = p.server.Serve(p) }()
	return p
}

func loopback(port int) string {
	return fmt.Sprintf("127.0.0.1:%d", port)
}

func (p *proxyFrontend) Accept() (net.Conn, error) {
	select {
	case conn := <-p.ready:
		return conn, nil
	case <-p.done:
		return nil, net.ErrClosed
	}
}

func (p *proxyFrontend) receive() {
	defer close(p.done)
	for {
		conn, err := p.Listener.Accept()
		if err != nil {
			return
		}
		go p.dispatch(conn)
	}
}

type bufferedConnection struct {
	net.Conn
	reader *bufio.Reader
}

func (c bufferedConnection) Read(b []byte) (int, error) {
	return c.reader.Read(b)
}

func (p *proxyFrontend) dispatch(conn net.Conn) {
	buffered := bufferedConnection{conn, bufio.NewReader(conn)}
	_ = conn.SetReadDeadline(time.Now().Add(5 * time.Second))
	first, err := buffered.reader.Peek(1)
	if err != nil {
		conn.Close()
		return
	}
	isTunnel := first[0] == 4 || first[0] == 5
	if first[0] == 'C' {
		method, _ := buffered.reader.Peek(len("CONNECT "))
		isTunnel = string(method) == "CONNECT "
	}
	_ = conn.SetReadDeadline(time.Time{})
	if !isTunnel {
		select {
		case p.ready <- buffered:
		case <-p.done:
			conn.Close()
		}
		return
	}
	defer conn.Close()
	if tcp, ok := conn.(*net.TCPConn); ok {
		_ = tcp.SetNoDelay(true)
	}
	upstream, err := net.DialTimeout("tcp", p.backend, 5*time.Second)
	if err != nil {
		return
	}
	defer upstream.Close()
	if tcp, ok := upstream.(*net.TCPConn); ok {
		_ = tcp.SetNoDelay(true)
	}
	p.track(conn.RemoteAddr().String(), upstream)
	done := make(chan struct{})
	go func() {
		defer close(done)
		if n := buffered.reader.Buffered(); n > 0 {
			chunk, err := buffered.reader.Peek(n)
			if err != nil {
				_ = upstream.(*net.TCPConn).CloseWrite()
				return
			}
			if _, err := upstream.Write(chunk); err != nil {
				_ = upstream.(*net.TCPConn).CloseWrite()
				return
			}
			_, _ = buffered.reader.Discard(n)
		}
		// Copy directly from raw *net.TCPConn so Go's TCPConn.ReadFrom fast-path engages.
		buf := copyBufPool.Get().(*[]byte)
		_, _ = io.CopyBuffer(upstream, conn, *buf)
		copyBufPool.Put(buf)
		_ = upstream.(*net.TCPConn).CloseWrite()
	}()
	buf := copyBufPool.Get().(*[]byte)
	_, _ = io.CopyBuffer(conn, upstream, *buf)
	copyBufPool.Put(buf)
	_ = conn.Close()
	<-done
}

func (p *proxyFrontend) track(peer string, upstream net.Conn) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if len(p.upstream) >= 4096 {
		clear(p.upstream)
	}
	p.upstream[peer] = upstream.LocalAddr().String()
}

func (p *proxyFrontend) sourceAddress(peer string) string {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.upstream[peer]
}

func (p *proxyFrontend) serveHTTP(w http.ResponseWriter, r *http.Request) {
	if r.URL.Scheme != "http" || r.URL.Host == "" || r.URL.User != nil {
		http.Error(w, "Expected an absolute HTTP URL", http.StatusBadRequest)
		return
	}
	address := r.URL.String()
	for _, rule := range p.rules.rewrites {
		if !rule.pattern.MatchString(address) {
			continue
		}
		if rule.status == http.StatusForbidden {
			w.WriteHeader(rule.status)
		} else {
			target := rule.pattern.ReplaceAllString(address, rule.replacement)
			http.Redirect(w, r, target, rule.status)
		}
		return
	}
	request := r.Clone(r.Context())
	request.RequestURI = ""
	removeHopHeaders(request.Header)
	if _, ok := request.Header["User-Agent"]; !ok {
		request.Header.Set("User-Agent", "")
	}
	response, err := p.transport.RoundTrip(request)
	if err != nil {
		if !errors.Is(err, context.Canceled) {
			http.Error(w, "Proxy connection failed", http.StatusBadGateway)
		}
		return
	}
	defer response.Body.Close()
	removeHopHeaders(response.Header)
	for name, values := range response.Header {
		w.Header()[name] = values
	}
	w.WriteHeader(response.StatusCode)
	buf := copyBufPool.Get().(*[]byte)
	_, _ = io.CopyBuffer(w, response.Body, *buf)
	copyBufPool.Put(buf)
}

func removeHopHeaders(header http.Header) {
	for _, value := range header.Values("Connection") {
		for _, field := range strings.Split(value, ",") {
			header.Del(strings.TrimSpace(field))
		}
	}
	for _, field := range []string{"Connection", "Proxy-Connection", "Keep-Alive", "Proxy-Authenticate",
		"Proxy-Authorization", "TE", "Trailer", "Transfer-Encoding", "Upgrade"} {
		header.Del(field)
	}
}
