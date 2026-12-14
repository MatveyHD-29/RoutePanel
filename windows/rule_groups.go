package main

import (
	"fmt"
	"net"
	"slices"
	"strings"
)

type ruleEntry struct {
	Kind   string `json:"kind"`
	Value  string `json:"value"`
	Policy string `json:"policy"`
	Extra  string `json:"extra,omitempty"`
	Raw    string `json:"raw"`
	Line   int    `json:"line,omitempty"`
}

type ruleGroup struct {
	Name     string      `json:"name"`
	Policy   string      `json:"policy"`
	Enabled  bool        `json:"enabled"`
	Icon     string      `json:"icon"`
	Implicit bool        `json:"implicit,omitempty"`
	Rules    []ruleEntry `json:"rules"`
	Start    int         `json:"start,omitempty"`
	End      int         `json:"end,omitempty"`
}

type parsedRulesView struct {
	Groups    []ruleGroup `json:"groups"`
	Ungrouped []ruleEntry `json:"ungrouped"`
}

var twoPartTLDs = map[string]bool{
	"co.uk": true, "org.uk": true, "ac.uk": true, "gov.uk": true,
	"com.ru": true, "org.ru": true, "net.ru": true, "spb.ru": true, "msk.ru": true,
	"com.ua": true, "org.ua": true, "net.ua": true, "kiev.ua": true,
	"com.au": true, "net.au": true, "org.au": true,
	"co.jp": true, "ne.jp": true, "or.jp": true,
	"com.cn": true, "net.cn": true, "org.cn": true,
	"com.br": true, "com.tr": true, "co.il": true, "co.kr": true,
}

func baseDomain(host string) string {
	host = strings.ToLower(strings.Trim(strings.TrimSpace(host), "."))
	if host == "" || net.ParseIP(host) != nil {
		return host
	}
	parts := strings.Split(host, ".")
	if len(parts) <= 2 {
		return host
	}
	lastTwo := parts[len(parts)-2] + "." + parts[len(parts)-1]
	if twoPartTLDs[lastTwo] && len(parts) >= 3 {
		return strings.Join(parts[len(parts)-3:], ".")
	}
	return lastTwo
}

func formatRuleLine(entry ruleEntry) string {
	kind := strings.ToUpper(strings.TrimSpace(entry.Kind))
	val := strings.TrimSpace(entry.Value)
	pol := strings.TrimSpace(entry.Policy)
	extra := strings.TrimSpace(entry.Extra)
	if kind == "FINAL" || kind == "MATCH" {
		return kind + "," + pol
	}
	if extra != "" {
		return kind + "," + val + "," + pol + "," + extra
	}
	return kind + "," + val + "," + pol
}

func parseRuleLine(raw string, lineNo int) (ruleEntry, bool) {
	clean := strings.TrimSpace(raw)
	if clean == "" || strings.HasPrefix(clean, "#") || strings.HasPrefix(clean, ";") {
		return ruleEntry{}, false
	}
	cols := splitOptions(clean)
	if len(cols) < 2 {
		return ruleEntry{}, false
	}
	kind := strings.ToUpper(cols[0])
	if kind == "FINAL" || kind == "MATCH" {
		return ruleEntry{Kind: kind, Policy: cols[1], Raw: clean, Line: lineNo}, true
	}
	if len(cols) < 3 {
		return ruleEntry{}, false
	}
	extra := ""
	if len(cols) > 3 {
		extra = strings.Join(cols[3:], ",")
	}
	return ruleEntry{
		Kind:   kind,
		Value:  cols[1],
		Policy: cols[2],
		Extra:  extra,
		Raw:    clean,
		Line:   lineNo,
	}, true
}

func parseGroupHeader(line string) (ruleGroup, bool) {
	trimmed := strings.TrimSpace(line)
	if !strings.HasPrefix(trimmed, "# @group ") {
		return ruleGroup{}, false
	}
	body := strings.TrimSpace(strings.TrimPrefix(trimmed, "# @group "))
	parts := strings.Split(body, "|")
	if len(parts) < 2 {
		return ruleGroup{}, false
	}
	g := ruleGroup{
		Name:    strings.TrimSpace(parts[0]),
		Policy:  strings.TrimSpace(parts[1]),
		Enabled: true,
		Icon:    "globe",
	}
	for _, p := range parts[2:] {
		k, v, ok := keyValue(p)
		if !ok {
			continue
		}
		switch strings.ToLower(k) {
		case "enabled":
			g.Enabled = strings.EqualFold(v, "true")
		case "icon":
			if v != "" {
				g.Icon = strings.TrimSpace(v)
			}
		}
	}
	if g.Name == "" || g.Policy == "" {
		return ruleGroup{}, false
	}
	return g, true
}

func formatGroupHeader(g ruleGroup) string {
	icon := strings.TrimSpace(g.Icon)
	if icon == "" {
		icon = "globe"
	}
	enabled := "false"
	if g.Enabled {
		enabled = "true"
	}
	return fmt.Sprintf("# @group %s | %s | enabled=%s | icon=%s", g.Name, g.Policy, enabled, icon)
}

func isBuiltinPolicy(p string) bool {
	switch strings.ToUpper(strings.TrimSpace(p)) {
	case "DIRECT", "PROXY", "REJECT", "REJECT-DROP":
		return true
	}
	return false
}

func parseRuleGroups(text string) parsedRulesView {
	view := parsedRulesView{Groups: []ruleGroup{}, Ungrouped: []ruleEntry{}}
	lines := strings.Split(strings.TrimPrefix(text, "\uFEFF"), "\n")
	section := ""
	var current *ruleGroup
	implicitByPolicy := make(map[string]*ruleGroup)
	var implicitOrder []string
	implicitActive := make(map[string]int)

	for idx, raw := range lines {
		lineNo := idx + 1
		clean := strings.TrimSpace(raw)
		if strings.HasPrefix(clean, "[") && strings.HasSuffix(clean, "]") {
			if current != nil {
				current.End = lineNo - 1
				view.Groups = append(view.Groups, *current)
				current = nil
			}
			section = strings.ToLower(strings.TrimSpace(clean[1 : len(clean)-1]))
			continue
		}
		if section != "rule" {
			continue
		}
		if header, ok := parseGroupHeader(clean); ok {
			if current != nil {
				current.End = lineNo - 1
				view.Groups = append(view.Groups, *current)
			}
			header.Start = lineNo
			header.Rules = []ruleEntry{}
			current = &header
			continue
		}
		if current != nil && strings.EqualFold(clean, "# @endgroup") {
			current.End = lineNo
			view.Groups = append(view.Groups, *current)
			current = nil
			continue
		}
		if current != nil {
			ruleText := clean
			if !current.Enabled && strings.HasPrefix(ruleText, "#") {
				ruleText = strings.TrimSpace(strings.TrimPrefix(ruleText, "#"))
			}
			if entry, ok := parseRuleLine(ruleText, lineNo); ok {
				current.Rules = append(current.Rules, entry)
			}
			continue
		}
		disabledImplicit := false
		ruleText := clean
		if strings.HasPrefix(ruleText, "# @off ") {
			disabledImplicit = true
			ruleText = strings.TrimSpace(strings.TrimPrefix(ruleText, "# @off "))
		}
		if entry, ok := parseRuleLine(ruleText, lineNo); ok {
			if entry.Kind != "FINAL" && entry.Kind != "MATCH" && !isBuiltinPolicy(entry.Policy) {
				key := strings.ToUpper(entry.Policy)
				g, exists := implicitByPolicy[key]
				if !exists {
					icon := "globe"
					lowerName := strings.ToLower(entry.Policy)
					if strings.Contains(lowerName, "gemini") {
						icon = "gemini"
					} else if strings.Contains(lowerName, "google") {
						icon = "google"
					}
					g = &ruleGroup{
						Name:     entry.Policy,
						Policy:   entry.Policy,
						Enabled:  false,
						Icon:     icon,
						Implicit: true,
						Rules:    []ruleEntry{},
					}
					implicitByPolicy[key] = g
					implicitOrder = append(implicitOrder, key)
				}
				g.Rules = append(g.Rules, entry)
				if !disabledImplicit {
					implicitActive[key]++
				}
				continue
			}
			if !disabledImplicit {
				view.Ungrouped = append(view.Ungrouped, entry)
			}
		}
	}
	if current != nil {
		current.End = len(lines)
		view.Groups = append(view.Groups, *current)
	}
	for _, key := range implicitOrder {
		g := implicitByPolicy[key]
		g.Enabled = implicitActive[key] > 0
		view.Groups = append(view.Groups, *g)
	}
	return view
}

func normalizeGroupEntries(entries []ruleEntry, policy string) []ruleEntry {
	seen := make(map[string]bool)
	result := make([]ruleEntry, 0, len(entries))
	for _, e := range entries {
		e.Kind = strings.ToUpper(strings.TrimSpace(e.Kind))
		e.Value = strings.TrimSpace(e.Value)
		e.Extra = strings.TrimSpace(e.Extra)
		e.Policy = policy
		if e.Kind == "" || (e.Kind != "FINAL" && e.Kind != "MATCH" && e.Value == "") {
			continue
		}
		if e.Kind == "DOMAIN" || e.Kind == "DOMAIN-SUFFIX" || e.Kind == "DOMAIN-KEYWORD" {
			e.Value = strings.ToLower(strings.Trim(e.Value, "."))
		}
		key := e.Kind + "|" + strings.ToLower(e.Value) + "|" + strings.ToLower(e.Extra)
		if seen[key] {
			continue
		}
		seen[key] = true
		e.Raw = formatRuleLine(e)
		result = append(result, e)
	}
	return result
}

func renderGroupLines(g ruleGroup, cr string) []string {
	entries := normalizeGroupEntries(g.Rules, g.Policy)
	out := make([]string, 0, len(entries)+2)
	out = append(out, formatGroupHeader(g)+cr)
	for _, e := range entries {
		line := formatRuleLine(e)
		if !g.Enabled {
			line = "# " + line
		}
		out = append(out, line+cr)
	}
	out = append(out, "# @endgroup"+cr)
	return out
}

func lineEndingParts(text string) (cr, nl string) {
	if strings.Contains(text, "\r\n") {
		return "\r", "\r\n"
	}
	return "", "\n"
}

func upsertRuleGroupText(text, originalName string, g ruleGroup) (string, error) {
	g.Name = strings.TrimSpace(g.Name)
	g.Policy = strings.TrimSpace(g.Policy)
	if g.Name == "" || strings.ContainsAny(g.Name, "|\r\n") {
		return "", fmt.Errorf("укажите корректное название группы")
	}
	if g.Policy == "" || strings.ContainsAny(g.Policy, ",|\r\n") {
		return "", fmt.Errorf("укажите политику для группы")
	}
	hasBOM := strings.HasPrefix(text, "\uFEFF")
	body := strings.TrimPrefix(text, "\uFEFF")
	cr, nl := lineEndingParts(body)
	parsed := parseRuleGroups(body)

	// Check name collision.
	for _, existing := range parsed.Groups {
		if strings.EqualFold(existing.Name, g.Name) && !strings.EqualFold(existing.Name, originalName) {
			return "", fmt.Errorf("группа правил с таким названием уже существует")
		}
	}

	block := renderGroupLines(g, cr)
	lines := strings.Split(body, "\n")

	// Replace existing group in place.
	if originalName != "" {
		for _, existing := range parsed.Groups {
			if strings.EqualFold(existing.Name, originalName) {
				if existing.Implicit {
					// Convert implicit policy group cleanly into an explicit # @group block,
					// removing the old scattered lines and inserting the unified block at top of [Rule].
					cleaned, err := deleteRuleGroupText(text, existing.Name)
					if err != nil {
						return "", err
					}
					return upsertRuleGroupText(cleaned, "", g)
				}
				startIdx := existing.Start - 1
				endIdx := existing.End // exclusive in slice terms since End is 1-based inclusive
				updated := slices.Concat(lines[:startIdx], block, lines[endIdx:])
				out := strings.Join(updated, "\n")
				if hasBOM {
					out = "\uFEFF" + out
				}
				return out, nil
			}
		}
	}

	// Insert new group at top of [Rule] section.
	for idx, line := range lines {
		if strings.EqualFold(strings.TrimSpace(line), "[Rule]") {
			lines[idx] = "[Rule]" + cr
			updated := slices.Concat(lines[:idx+1], block, lines[idx+1:])
			out := strings.Join(updated, "\n")
			if hasBOM {
				out = "\uFEFF" + out
			}
			return out, nil
		}
	}

	// No [Rule] section yet — append one.
	trimmed := strings.TrimRight(body, "\r\n")
	extra := "[Rule]" + nl + strings.Join(block, "\n") + nl
	out := extra
	if trimmed != "" {
		out = trimmed + nl + nl + extra
	}
	if hasBOM {
		out = "\uFEFF" + out
	}
	return out, nil
}

func toggleRuleGroupText(text, name string, enabled bool) (string, error) {
	parsed := parseRuleGroups(text)
	for _, g := range parsed.Groups {
		if strings.EqualFold(g.Name, name) {
			if g.Implicit {
				return toggleImplicitPolicyText(text, g.Policy, enabled), nil
			}
			g.Enabled = enabled
			return upsertRuleGroupText(text, g.Name, g)
		}
	}
	return "", fmt.Errorf("группа правил не найдена")
}

func toggleImplicitPolicyText(text, policy string, enabled bool) string {
	hasBOM := strings.HasPrefix(text, "\uFEFF")
	body := strings.TrimPrefix(text, "\uFEFF")
	cr, _ := lineEndingParts(body)
	lines := strings.Split(body, "\n")
	section := ""
	inExplicit := false
	for idx, raw := range lines {
		clean := strings.TrimSpace(raw)
		if strings.HasPrefix(clean, "[") && strings.HasSuffix(clean, "]") {
			section = strings.ToLower(strings.TrimSpace(clean[1 : len(clean)-1]))
			inExplicit = false
			continue
		}
		if section != "rule" {
			continue
		}
		if _, ok := parseGroupHeader(clean); ok {
			inExplicit = true
			continue
		}
		if inExplicit && strings.EqualFold(clean, "# @endgroup") {
			inExplicit = false
			continue
		}
		if inExplicit {
			continue
		}
		isOff := strings.HasPrefix(clean, "# @off ")
		ruleText := clean
		if isOff {
			ruleText = strings.TrimSpace(strings.TrimPrefix(clean, "# @off "))
		}
		entry, ok := parseRuleLine(ruleText, idx+1)
		if !ok || entry.Kind == "FINAL" || entry.Kind == "MATCH" || !strings.EqualFold(entry.Policy, policy) {
			continue
		}
		if enabled && isOff {
			lines[idx] = ruleText + cr
		} else if !enabled && !isOff {
			lines[idx] = "# @off " + ruleText + cr
		}
	}
	out := strings.Join(lines, "\n")
	if hasBOM {
		out = "\uFEFF" + out
	}
	return out
}

func deleteRuleGroupText(text, name string) (string, error) {
	hasBOM := strings.HasPrefix(text, "\uFEFF")
	body := strings.TrimPrefix(text, "\uFEFF")
	parsed := parseRuleGroups(body)
	for _, g := range parsed.Groups {
		if strings.EqualFold(g.Name, name) {
			lines := strings.Split(body, "\n")
			if g.Implicit {
				// Remove all lines belonging to this implicit policy.
				toDrop := make(map[int]bool, len(g.Rules))
				for _, r := range g.Rules {
					toDrop[r.Line-1] = true
				}
				var kept []string
				for i, line := range lines {
					if !toDrop[i] {
						kept = append(kept, line)
					}
				}
				out := strings.Join(kept, "\n")
				if hasBOM {
					out = "\uFEFF" + out
				}
				return out, nil
			}
			updated := slices.Delete(lines, g.Start-1, g.End)
			out := strings.Join(updated, "\n")
			if hasBOM {
				out = "\uFEFF" + out
			}
			return out, nil
		}
	}
	return "", fmt.Errorf("группа правил не найдена")
}

func addRulesToGroupText(text, groupName, policy, icon string, entries []ruleEntry) (string, int, error) {
	if len(entries) == 0 {
		return "", 0, fmt.Errorf("выберите хотя бы одно правило")
	}
	parsed := parseRuleGroups(text)
	for _, g := range parsed.Groups {
		if strings.EqualFold(g.Name, groupName) {
			before := len(normalizeGroupEntries(g.Rules, g.Policy))
			g.Rules = append(g.Rules, entries...)
			after := len(normalizeGroupEntries(g.Rules, g.Policy))
			updated, err := upsertRuleGroupText(text, g.Name, g)
			return updated, after - before, err
		}
	}
	if strings.TrimSpace(policy) == "" {
		policy = "DIRECT"
	}
	g := ruleGroup{
		Name:    groupName,
		Policy:  policy,
		Enabled: true,
		Icon:    icon,
		Rules:   entries,
	}
	added := len(normalizeGroupEntries(g.Rules, g.Policy))
	updated, err := upsertRuleGroupText(text, "", g)
	return updated, added, err
}

func deleteManualRuleText(text string, lineNo int, raw string) (string, error) {
	hasBOM := strings.HasPrefix(text, "\uFEFF")
	body := strings.TrimPrefix(text, "\uFEFF")
	lines := strings.Split(body, "\n")
	if lineNo >= 1 && lineNo <= len(lines) && strings.TrimSpace(lines[lineNo-1]) == strings.TrimSpace(raw) {
		lines = slices.Delete(lines, lineNo-1, lineNo)
		out := strings.Join(lines, "\n")
		if hasBOM {
			out = "\uFEFF" + out
		}
		return out, nil
	}
	return "", fmt.Errorf("правило изменилось, обновите страницу")
}
