package main

import (
	"encoding/json"
	"fmt"
	"net/url"
	"os"
	"slices"
	"strings"
)

type shadowrocketServer struct {
	Type     string `json:"type"`
	ID       string `json:"uuid"`
	Title    string `json:"title"`
	Host     string `json:"host"`
	Port     string `json:"port"`
	User     string `json:"user"`
	Password string `json:"password"`
	Data     string `json:"data"`
	UDP      int    `json:"udp"`
	Obfs     string `json:"obfs"`
	Proto    string `json:"proto"`
}

func (app *application) importShadowrocket(path, cachedLink string) error {
	data, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	var servers []shadowrocketServer
	if err := json.Unmarshal(data, &servers); err != nil {
		return fmt.Errorf("некорректный экспорт Shadowrocket")
	}
	for index, srv := range servers {
		id := strings.ToLower(srv.ID)
		if id == "" {
			id = randomID()
		}
		name := srv.Title
		switch strings.ToLower(srv.Type) {
		case "subscribe":
			parsed, err := safeRemoteURL(srv.Host)
			if err != nil {
				return fmt.Errorf("строка подписки %d: %w", index+1, err)
			}
			if name == "" {
				name = parsed.Hostname()
			}
			if !slices.ContainsFunc(app.state.Subscriptions, func(s subscription) bool { return s.ID == id || s.URL == parsed.String() }) {
				app.state.Subscriptions = append(app.state.Subscriptions, subscription{ID: id, Name: name, URL: parsed.String(), Usage: srv.Data})
			}
		case "socks5":
			outbound, err := serverFields(srv.Host, srv.Port)
			if err != nil {
				return fmt.Errorf("сервер %d: %w", index+1, err)
			}
			outbound["type"], outbound["version"] = "socks", "5"
			if srv.User != "" {
				outbound["username"], outbound["password"] = srv.User, srv.Password
			}
			if srv.UDP == 0 {
				outbound["network"] = "tcp"
			}
			if (srv.Obfs != "" && srv.Obfs != "none") || (srv.Proto != "" && srv.Proto != "none") {
				return fmt.Errorf("сервер %d: нестандартная настройка SOCKS5", index+1)
			}
			if name == "" {
				name = srv.Host + ":" + srv.Port
			}
			if !slices.ContainsFunc(app.state.Profiles, func(p profile) bool { return p.ID == id }) {
				app.state.Profiles = append(app.state.Profiles, profile{ID: id, Name: name, Outbound: outbound})
			}
		default:
			return fmt.Errorf("сервер %d: тип %s пока не поддерживается при импорте JSON", index+1, srv.Type)
		}
	}
	if cachedLink != "" {
		raw, err := os.ReadFile(cachedLink)
		if err != nil {
			return err
		}
		lines := strings.SplitN(strings.TrimPrefix(string(raw), "\uFEFF"), "\n", 2)
		p, err := parseProfile(strings.TrimSpace(lines[0]))
		if err != nil {
			return err
		}
		if len(lines) > 1 {
			source, err := url.Parse(strings.TrimSpace(lines[1]))
			if err != nil {
				return fmt.Errorf("некорректный адрес подписки для сохранённого сервера")
			}
			for _, sub := range app.state.Subscriptions {
				endpoint, _ := url.Parse(sub.URL)
				if source.Hostname() != "" && strings.EqualFold(endpoint.Hostname(), source.Hostname()) {
					p.Source = sub.ID
					break
				}
			}
		}
		for _, current := range app.state.Profiles {
			if profileKey(current) == profileKey(p) {
				p.ID = current.ID
				break
			}
		}
		if !slices.ContainsFunc(app.state.Profiles, func(current profile) bool { return current.ID == p.ID }) {
			app.state.Profiles = append(app.state.Profiles, p)
		}
		app.state.ActiveProfile = p.ID
	}
	app.selectProfile()
	return app.save()
}
