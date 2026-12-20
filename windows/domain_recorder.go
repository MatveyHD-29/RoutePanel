package main

import (
	"net"
	"regexp"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

var (
	logInboundDest  = regexp.MustCompile(`inbound(?: packet)? connection to (\S+)`)
	logOutboundDest = regexp.MustCompile(`outbound/[^\[]+\[([^\]]+)\]: outbound(?: packet)? connection to (\S+)`)
)

type domainHit struct {
	Host      string    `json:"host"`
	Base      string    `json:"base"`
	Hits      int       `json:"hits"`
	LastRoute string    `json:"lastRoute"`
	LastSeen  time.Time `json:"lastSeen"`
}

type recordedDomainGroup struct {
	Base      string      `json:"base"`
	TotalHits int         `json:"totalHits"`
	LastRoute string      `json:"lastRoute"`
	LastSeen  time.Time   `json:"lastSeen"`
	Hosts     []domainHit `json:"hosts"`
}

type domainRecorder struct {
	mu        sync.Mutex
	enabled   atomic.Bool
	startedAt time.Time
	domains   map[string]*domainHit
	connHosts map[string]string
	seenConns map[string]struct{}
}

func newDomainRecorder() *domainRecorder {
	return &domainRecorder{
		startedAt: time.Now(),
		domains:   make(map[string]*domainHit),
		connHosts: make(map[string]string),
		seenConns: make(map[string]struct{}),
	}
}

func (r *domainRecorder) isEnabled() bool {
	return r != nil && r.enabled.Load()
}

func (r *domainRecorder) setEnabled(on bool) {
	if r == nil {
		return
	}
	r.enabled.Store(on)
	if on {
		r.mu.Lock()
		if r.startedAt.IsZero() {
			r.startedAt = time.Now()
		}
		r.mu.Unlock()
	}
}

func (r *domainRecorder) reset() time.Time {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.startedAt = time.Now()
	clear(r.domains)
	clear(r.connHosts)
	clear(r.seenConns)
	return r.startedAt
}

func (r *domainRecorder) recordTime() time.Time {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.startedAt
}

func extractDomainHost(endpoint string) string {
	endpoint = strings.TrimSpace(endpoint)
	if endpoint == "" {
		return ""
	}
	host := endpoint
	if h, _, err := net.SplitHostPort(endpoint); err == nil {
		host = h
	}
	host = strings.ToLower(strings.Trim(host, "[]."))
	if host == "" || net.ParseIP(host) != nil || !strings.Contains(host, ".") {
		return ""
	}
	return host
}

func (r *domainRecorder) record(host, route string) {
	if host == "" {
		return
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.domains) >= 2000 {
		// Trim oldest quarter to stay bounded.
		type pair struct {
			k string
			t time.Time
		}
		all := make([]pair, 0, len(r.domains))
		for k, v := range r.domains {
			all = append(all, pair{k, v.LastSeen})
		}
		sort.Slice(all, func(i, j int) bool { return all[i].t.Before(all[j].t) })
		for _, p := range all[:len(all)/4] {
			delete(r.domains, p.k)
		}
	}
	hit, ok := r.domains[host]
	if !ok {
		hit = &domainHit{Host: host, Base: baseDomain(host)}
		r.domains[host] = hit
	}
	hit.Hits++
	hit.LastSeen = time.Now()
	if route != "" {
		hit.LastRoute = route
	}
}

func (r *domainRecorder) observeLogLine(line string, routeLabels map[string]string) {
	if !r.enabled.Load() {
		return
	}
	if m := logOutboundDest.FindStringSubmatch(line); len(m) == 3 {
		tag := m[1]
		if label := routeLabels[tag]; label != "" {
			tag = label
		}
		if host := extractDomainHost(m[2]); host != "" {
			r.record(host, tag)
		}
		return
	}
	if m := logInboundDest.FindStringSubmatch(line); len(m) == 2 {
		host := extractDomainHost(m[1])
		if host != "" {
			if idMatch := logConnectionID.FindStringSubmatch(line); len(idMatch) == 2 {
				r.mu.Lock()
				if len(r.connHosts) >= 2000 {
					clear(r.connHosts)
				}
				r.connHosts[idMatch[1]] = host
				r.mu.Unlock()
			}
			r.record(host, "")
		}
		return
	}
	if idMatch := logConnectionID.FindStringSubmatch(line); len(idMatch) == 2 {
		if m := outboundRoute.FindStringSubmatch(line); len(m) == 2 {
			r.mu.Lock()
			host := r.connHosts[idMatch[1]]
			r.mu.Unlock()
			if host != "" {
				tag := m[1]
				if label := routeLabels[tag]; label != "" {
					tag = label
				}
				r.record(host, tag)
			}
		}
	}
}

func (r *domainRecorder) observeConnections(connections object, routeLabels map[string]string) {
	if !r.enabled.Load() {
		return
	}
	list, ok := connections["connections"].([]any)
	if !ok {
		return
	}
	for _, raw := range list {
		conn, ok := raw.(map[string]any)
		if !ok {
			continue
		}
		meta, _ := conn["metadata"].(map[string]any)
		host, _ := meta["host"].(string)
		if host == "" {
			host, _ = meta["sniffHost"].(string)
		}
		if host == "" {
			host, _ = meta["domain"].(string)
		}
		host = extractDomainHost(host)
		if host == "" {
			continue
		}
		connID, _ := conn["id"].(string)
		route := ""
		if chains, ok := conn["chains"].([]any); ok && len(chains) > 0 {
			parts := make([]string, 0, len(chains))
			for _, c := range chains {
				tag, _ := c.(string)
				if label := routeLabels[tag]; label != "" {
					tag = label
				}
				if tag != "" {
					parts = append(parts, tag)
				}
			}
			route = strings.Join(parts, " → ")
		}
		r.mu.Lock()
		isNewConn := true
		if connID != "" {
			if _, seen := r.seenConns[connID]; seen {
				isNewConn = false
			} else {
				if len(r.seenConns) >= 4000 {
					clear(r.seenConns)
				}
				r.seenConns[connID] = struct{}{}
			}
		}
		hit, exists := r.domains[host]
		if !exists {
			if len(r.domains) >= 2000 {
				type pair struct {
					k string
					t time.Time
				}
				all := make([]pair, 0, len(r.domains))
				for k, v := range r.domains {
					all = append(all, pair{k, v.LastSeen})
				}
				sort.Slice(all, func(i, j int) bool { return all[i].t.Before(all[j].t) })
				for _, p := range all[:len(all)/4] {
					delete(r.domains, p.k)
				}
			}
			hit = &domainHit{Host: host, Base: baseDomain(host), Hits: 1, LastSeen: time.Now()}
			r.domains[host] = hit
		} else if isNewConn {
			hit.Hits++
			hit.LastSeen = time.Now()
		}
		if route != "" {
			hit.LastRoute = route
		}
		r.mu.Unlock()
	}
}

func (r *domainRecorder) snapshot(sinceSeconds int) []recordedDomainGroup {
	r.mu.Lock()
	defer r.mu.Unlock()
	var cutoff time.Time
	if sinceSeconds > 0 {
		cutoff = time.Now().Add(-time.Duration(sinceSeconds) * time.Second)
	}
	grouped := make(map[string]*recordedDomainGroup)
	for _, hit := range r.domains {
		if !cutoff.IsZero() && hit.LastSeen.Before(cutoff) {
			continue
		}
		g, ok := grouped[hit.Base]
		if !ok {
			g = &recordedDomainGroup{Base: hit.Base}
			grouped[hit.Base] = g
		}
		g.Hosts = append(g.Hosts, *hit)
		g.TotalHits += hit.Hits
		if hit.LastSeen.After(g.LastSeen) {
			g.LastSeen = hit.LastSeen
			if hit.LastRoute != "" {
				g.LastRoute = hit.LastRoute
			}
		} else if g.LastRoute == "" && hit.LastRoute != "" {
			g.LastRoute = hit.LastRoute
		}
	}
	result := make([]recordedDomainGroup, 0, len(grouped))
	for _, g := range grouped {
		sort.Slice(g.Hosts, func(i, j int) bool {
			if g.Hosts[i].Hits != g.Hosts[j].Hits {
				return g.Hosts[i].Hits > g.Hosts[j].Hits
			}
			return g.Hosts[i].Host < g.Hosts[j].Host
		})
		result = append(result, *g)
	}
	sort.Slice(result, func(i, j int) bool {
		return result[i].LastSeen.After(result[j].LastSeen)
	})
	return result
}
