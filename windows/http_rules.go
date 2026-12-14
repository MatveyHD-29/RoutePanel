package main

import (
	"fmt"
	"regexp"
	"strconv"
	"strings"
)

type agentRule struct {
	pattern *regexp.Regexp
	user    string
}

type urlRewrite struct {
	pattern     *regexp.Regexp
	replacement string
	status      int
}

type httpRules struct {
	agents   []agentRule
	rewrites []urlRewrite
}

func (r httpRules) enabled() bool {
	return len(r.agents) != 0 || len(r.rewrites) != 0
}

func (r *httpRules) addAgent(value string) (string, error) {
	value = strings.Trim(value, `"'`)
	if value == "" {
		return "", fmt.Errorf("USER-AGENT: пустой шаблон")
	}
	pattern := strings.NewReplacer(`\*`, ".*", `\?`, ".").Replace(regexp.QuoteMeta(value))
	agent := agentRule{
		pattern: regexp.MustCompile("(?is)^" + pattern + "$"),
		user:    fmt.Sprintf("agent-%d", len(r.agents)+1),
	}
	r.agents = append(r.agents, agent)
	return agent.user, nil
}

func (r httpRules) agentFor(value string) string {
	if value != "" {
		for _, agent := range r.agents {
			if agent.pattern.MatchString(value) {
				return agent.user
			}
		}
	}
	return ""
}

var rewriteFields = regexp.MustCompile(`^(?:'([^']*)'|"([^"]*)"|(\S+))\s+(?:'([^']*)'|"([^"]*)"|(\S+))\s+(301|302|307|308|reject)$`)

func (r *httpRules) addRewrite(line string) error {
	fields := rewriteFields.FindStringSubmatch(line)
	if len(fields) == 0 {
		return fmt.Errorf("ожидается шаблон, адрес и код перенаправления либо reject")
	}
	pattern, err := regexp.Compile(fields[1] + fields[2] + fields[3])
	if err != nil {
		return fmt.Errorf("неподдерживаемое регулярное выражение")
	}
	status, err := strconv.Atoi(fields[7])
	if err != nil {
		status = 403
	}
	replacement := fields[4] + fields[5] + fields[6]
	r.rewrites = append(r.rewrites, urlRewrite{pattern, replacement, status})
	return nil
}
