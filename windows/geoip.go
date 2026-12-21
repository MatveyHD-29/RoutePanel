package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

type geoInfo struct {
	Found       bool    `json:"found"`
	Country     string  `json:"country"`
	CountryCode string  `json:"countryCode"`
	City        string  `json:"city"`
	Lat         float64 `json:"lat"`
	Lon         float64 `json:"lon"`
	IP          string  `json:"ip"`
}

var (
	geoCacheMu    sync.Mutex
	geoCache      = make(map[string]geoInfo)
	geoCacheFile  string
	geoSaveTimer  *time.Timer
	geoSem        = make(chan struct{}, 3)
	geoClient  = &http.Client{
		Timeout: 3500 * time.Millisecond,
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}

	cgnatPrefix  = netip.MustParsePrefix("100.64.0.0/10")
	fakeIPPrefix = netip.MustParsePrefix("198.18.0.0/15")
	doc1Prefix   = netip.MustParsePrefix("192.0.2.0/24")
	doc2Prefix   = netip.MustParsePrefix("198.51.100.0/24")
	doc3Prefix   = netip.MustParsePrefix("203.0.113.0/24")
)

func isPublicGlobalAddr(addr netip.Addr) bool {
	addr = addr.Unmap()
	if !addr.IsValid() || addr.IsUnspecified() || addr.IsLoopback() || addr.IsPrivate() ||
		addr.IsLinkLocalUnicast() || addr.IsLinkLocalMulticast() || addr.IsMulticast() {
		return false
	}
	if addr.Is4() {
		if cgnatPrefix.Contains(addr) || fakeIPPrefix.Contains(addr) ||
			doc1Prefix.Contains(addr) || doc2Prefix.Contains(addr) || doc3Prefix.Contains(addr) ||
			addr == netip.AddrFrom4([4]byte{255, 255, 255, 255}) {
			return false
		}
	}
	return true
}

func lookupGeoIP(ctx context.Context, host string) (geoInfo, error) {
	host = strings.Trim(strings.TrimSpace(host), "[]")
	if host == "" {
		return lookupSelfGeoIP(ctx)
	}
	if len(host) > 253 || strings.ContainsAny(host, "/\\ \t\r\n?#") {
		return geoInfo{}, fmt.Errorf("invalid host")
	}
	geoCacheMu.Lock()
	if cached, ok := geoCache[host]; ok {
		geoCacheMu.Unlock()
		return cached, nil
	}
	geoCacheMu.Unlock()

	ipStr := host
	if _, err := netip.ParseAddr(host); err != nil {
		resolveCtx, cancel := context.WithTimeout(ctx, 2*time.Second)
		addrs, lookupErr := net.DefaultResolver.LookupNetIP(resolveCtx, "ip", host)
		cancel()
		if lookupErr != nil || len(addrs) == 0 {
			return geoInfo{Found: false}, nil
		}
		ipStr = addrs[0].Unmap().String()
	}
	parsedAddr, err := netip.ParseAddr(ipStr)
	if err != nil || !isPublicGlobalAddr(parsedAddr) {
		info := geoInfo{Found: false}
		cacheGeo(host, info)
		return info, nil
	}
	cleanIP := parsedAddr.Unmap().String()

	select {
	case geoSem <- struct{}{}:
		defer func() { <-geoSem }()
	case <-ctx.Done():
		return geoInfo{}, ctx.Err()
	}

	// Double-check cache after acquiring semaphore.
	geoCacheMu.Lock()
	if cached, ok := geoCache[host]; ok {
		geoCacheMu.Unlock()
		return cached, nil
	}
	geoCacheMu.Unlock()

	// Strictly HTTPS-only so proxy/VPN server IPs are never exposed in plaintext HTTP to ISP DPI.
	info, ok := fetchIPWhoIs(ctx, cleanIP)
	if !ok {
		info, ok = fetchGeoJS(ctx, cleanIP)
	}
	if !ok {
		return geoInfo{Found: false}, nil
	}
	cacheGeo(host, info)
	return info, nil
}

func loadGeoCache(dir string) {
	path := filepath.Join(dir, "geoip-cache.json")
	geoCacheMu.Lock()
	geoCacheFile = path
	geoCacheMu.Unlock()
	raw, err := os.ReadFile(path)
	if err != nil {
		return
	}
	var saved map[string]geoInfo
	if json.Unmarshal(raw, &saved) != nil || len(saved) == 0 {
		return
	}
	geoCacheMu.Lock()
	for k, v := range saved {
		if v.Found {
			geoCache[k] = v
		}
	}
	geoCacheMu.Unlock()
}

func flushGeoCache() {
	geoCacheMu.Lock()
	path := geoCacheFile
	if path == "" {
		geoCacheMu.Unlock()
		return
	}
	snapshot := make(map[string]geoInfo, len(geoCache))
	for k, v := range geoCache {
		if v.Found {
			snapshot[k] = v
		}
	}
	geoCacheMu.Unlock()
	raw, err := json.Marshal(snapshot)
	if err != nil {
		return
	}
	tmp := path + ".tmp"
	if os.WriteFile(tmp, raw, 0600) == nil {
		_ = os.Rename(tmp, path)
	}
}

func cacheGeo(host string, info geoInfo) {
	geoCacheMu.Lock()
	if len(geoCache) >= 512 {
		clear(geoCache)
	}
	geoCache[host] = info
	if info.Found && geoCacheFile != "" {
		if geoSaveTimer != nil {
			geoSaveTimer.Stop()
		}
		geoSaveTimer = time.AfterFunc(2*time.Second, flushGeoCache)
	}
	geoCacheMu.Unlock()
}

var (
	selfGeoMu    sync.Mutex
	selfGeoCache geoInfo
	selfGeoAt    time.Time
)

func lookupSelfGeoIP(ctx context.Context) (geoInfo, error) {
	selfGeoMu.Lock()
	if selfGeoCache.Found && time.Since(selfGeoAt) < 10*time.Minute {
		cached := selfGeoCache
		selfGeoMu.Unlock()
		return cached, nil
	}
	selfGeoMu.Unlock()

	info, ok := fetchIPWhoIs(ctx, "")
	if !ok {
		info, ok = fetchGeoJS(ctx, "")
	}
	if !ok {
		return geoInfo{Found: false}, nil
	}
	selfGeoMu.Lock()
	selfGeoCache = info
	selfGeoAt = time.Now()
	selfGeoMu.Unlock()
	return info, nil
}

func fetchIPWhoIs(ctx context.Context, ip string) (geoInfo, bool) {
	reqCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	endpoint := "https://ipwho.is/?lang=ru"
	if ip != "" {
		endpoint = "https://ipwho.is/" + url.PathEscape(ip) + "?lang=ru"
	}
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, endpoint, nil)
	if err != nil {
		return geoInfo{}, false
	}
	req.Header.Set("User-Agent", "RoutePanel/0.1")
	resp, err := geoClient.Do(req)
	if err != nil {
		return geoInfo{}, false
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return geoInfo{}, false
	}
	var raw struct {
		Success     bool    `json:"success"`
		Country     string  `json:"country"`
		CountryCode string  `json:"country_code"`
		City        string  `json:"city"`
		Latitude    float64 `json:"latitude"`
		Longitude   float64 `json:"longitude"`
		IP          string  `json:"ip"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 16*1024)).Decode(&raw); err != nil || !raw.Success {
		return geoInfo{}, false
	}
	return geoInfo{
		Found:       true,
		Country:     raw.Country,
		CountryCode: raw.CountryCode,
		City:        raw.City,
		Lat:         raw.Latitude,
		Lon:         raw.Longitude,
		IP:          raw.IP,
	}, true
}

func fetchGeoJS(ctx context.Context, ip string) (geoInfo, bool) {
	reqCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	endpoint := "https://get.geojs.io/v1/ip/geo.json"
	if ip != "" {
		endpoint = "https://get.geojs.io/v1/ip/geo/" + url.PathEscape(ip) + ".json"
	}
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, endpoint, nil)
	if err != nil {
		return geoInfo{}, false
	}
	req.Header.Set("User-Agent", "RoutePanel/0.1")
	resp, err := geoClient.Do(req)
	if err != nil {
		return geoInfo{}, false
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return geoInfo{}, false
	}
	var raw struct {
		Country     string `json:"country"`
		CountryCode string `json:"country_code"`
		City        string `json:"city"`
		Latitude    string `json:"latitude"`
		Longitude   string `json:"longitude"`
		IP          string `json:"ip"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 16*1024)).Decode(&raw); err != nil || raw.CountryCode == "" {
		return geoInfo{}, false
	}
	lat, latErr := strconv.ParseFloat(raw.Latitude, 64)
	lon, lonErr := strconv.ParseFloat(raw.Longitude, 64)
	if latErr != nil || lonErr != nil {
		return geoInfo{}, false
	}
	return geoInfo{
		Found:       true,
		Country:     raw.Country,
		CountryCode: raw.CountryCode,
		City:        raw.City,
		Lat:         lat,
		Lon:         lon,
		IP:          raw.IP,
	}, true
}
