package main

import (
	"fmt"
	"regexp"
	"slices"
	"strconv"
	"strings"
)

var groupOptionKeys = []string{"url", "interval", "timeout", "tolerance", "select", "policy-regex-filter", "use"}
var groupKinds = []string{"select", "fallback", "url-test"}

type groupEdit struct {
	Name     string            `json:"name"`
	Kind     string            `json:"kind"`
	Line     int               `json:"line"`
	Original string            `json:"original,omitempty"`
	Members  []string          `json:"members"`
	Options  map[string]string `json:"options"`
}

func documentGroups(text string) []groupEdit {
	var groups []groupEdit
	for _, line := range parseDocument(text) {
		if line.Section != "proxy group" {
			continue
		}
		name, definition, ok := keyValue(line.Text)
		if !ok {
			continue
		}
		options := splitOptions(definition)
		group := groupEdit{Name: name, Kind: options[0], Line: line.Number, Original: line.Text, Options: map[string]string{}}
		for _, token := range options[1:] {
			if key, val, setting := keyValue(token); setting {
				if contains(groupOptionKeys, key) {
					group.Options[key] = val
				}
			} else {
				group.Members = append(group.Members, token)
			}
		}
		groups = append(groups, group)
	}
	return groups
}

func (app *application) saveGroup(input actionInput) (object, error) {
	if input.Group == nil {
		return nil, fmt.Errorf("укажите группу")
	}
	doc := app.configDocument(input.Name)
	if doc == nil {
		return nil, fmt.Errorf("файл конфигурации не найден")
	}
	lines := strings.Split(doc.Text, "\n")
	updated, err := updateGroupText(doc.Text, lines, *input.Group)
	if err != nil {
		return nil, err
	}
	return object{}, app.saveDocumentText(doc, updated)
}

func (app *application) configDocument(name string) *document {
	if strings.HasSuffix(strings.ToLower(name), ".js") {
		return nil
	}
	for _, pool := range [][]document{app.state.Documents, app.state.Modules} {
		for index := range pool {
			if pool[index].Name == name {
				return &pool[index]
			}
		}
	}
	return nil
}

func (app *application) saveDocumentText(doc *document, updated string) error {
	previous := doc.Text
	doc.Text = updated
	if err := app.save(); err != nil {
		doc.Text = previous
		return err
	}
	return nil
}

func updateGroupText(text string, lines []string, group groupEdit) (string, error) {
	name, kind := strings.TrimSpace(group.Name), strings.ToLower(group.Kind)
	if name == "" || strings.ContainsAny(name, "=,[]\r\n;#") || contains([]string{"DIRECT", "PROXY", "REJECT", "REJECT-DROP"}, strings.ToUpper(name)) {
		return "", fmt.Errorf("некорректное имя группы")
	}
	if !contains(groupKinds, kind) {
		return "", fmt.Errorf("выберите поддерживаемый тип группы")
	}
	var existing *groupEdit
	for _, entry := range documentGroups(text) {
		if entry.Line == group.Line && entry.Original == group.Original {
			existing = &entry
		} else if strings.EqualFold(name, entry.Name) {
			return "", fmt.Errorf("группа с таким именем уже есть или была изменена")
		}
	}
	if group.Line != 0 && (existing == nil || existing.Name != name) {
		return "", fmt.Errorf("группа была изменена. Откройте её заново")
	}
	tokens := []string{kind}
	for _, value := range group.Members {
		if value == "" || strings.EqualFold(value, name) || strings.ContainsAny(value, ",=\r\n") {
			return "", fmt.Errorf("укажите допустимые участники группы")
		}
		tokens = append(tokens, value)
	}
	if len(group.Members) == 0 && strings.TrimSpace(group.Options["policy-regex-filter"]) == "" && group.Options["use"] != "true" {
		return "", fmt.Errorf("добавьте участника или фильтр по имени")
	}
	for _, key := range groupOptionKeys {
		value := strings.TrimSpace(group.Options[key])
		if value == "" {
			continue
		}
		if strings.ContainsAny(value, "\r\n") || len(splitOptions(key+"="+value)) != 1 {
			return "", fmt.Errorf("некорректное значение параметра %s", key)
		}
		switch key {
		case "url":
			if _, err := safeRemoteURL(value); err != nil {
				return "", fmt.Errorf("некорректный адрес для проверки")
			}
		case "policy-regex-filter":
			if _, err := regexp.Compile(value); err != nil {
				return "", fmt.Errorf("некорректное регулярное выражение")
			}
		case "interval", "timeout", "tolerance", "select":
			number, err := strconv.Atoi(value)
			limit := 65535
			if key == "interval" || key == "timeout" {
				limit = 86400
			}
			if err != nil || number < 0 || number > limit || (number == 0 && (key == "interval" || key == "timeout")) {
				return "", fmt.Errorf("некорректное число для %s", key)
			}
		case "use":
			if value != "true" && value != "false" {
				return "", fmt.Errorf("некорректное значение use")
			}
		}
		tokens = append(tokens, key+"="+value)
	}
	if existing != nil {
		_, definition, _ := keyValue(existing.Original)
		for _, option := range splitOptions(definition)[1:] {
			if key, _, setting := keyValue(option); setting && !contains(groupOptionKeys, key) {
				tokens = append(tokens, option)
			}
		}
	}
	newLine := name + " = " + strings.Join(tokens, ", ")
	if existing != nil {
		index := existing.Line - 1
		line := lines[index]
		if strings.HasPrefix(line, "\uFEFF") {
			newLine = "\uFEFF" + newLine
		}
		if strings.HasSuffix(line, "\r") {
			newLine += "\r"
		}
		lines[index] = newLine
		return strings.Join(lines, "\n"), nil
	}
	if strings.Contains(text, "\r\n") {
		newLine += "\r"
	}
	for index, line := range lines {
		if strings.EqualFold(strings.TrimSpace(strings.TrimPrefix(line, "\uFEFF")), "[Proxy Group]") {
			return strings.Join(slices.Insert(lines, index+1, newLine), "\n"), nil
		}
	}
	lineBreak := "\n"
	if strings.HasSuffix(newLine, "\r") {
		lineBreak = "\r\n"
	}
	return strings.TrimRight(text, "\r\n") + lineBreak + lineBreak + "[Proxy Group]" + lineBreak + newLine + "\n", nil
}
