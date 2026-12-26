package httpapi

import (
	"bytes"
	"fmt"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"strings"
	"testing"
	"time"
)

func TestLimiterMemoryIsBounded(t *testing.T) {
	l := newKeyedLimiter(5)
	now := time.Unix(1_800_000_000, 0)
	for i := range limiterMaxKeys + 500 {
		l.allow(fmt.Sprint("flood", i), now)
	}
	if n := len(l.buckets); n != limiterMaxKeys {
		t.Errorf("%d keys after a flood, want at most %d", n, limiterMaxKeys)
	}
	// A new client still gets its turn during the flood.
	if !l.allow("parent", now) {
		t.Error("a new key was refused because the limiter was full")
	}
	l.allow("parent", now.Add(time.Minute))
	if n := len(l.buckets); n != 1 {
		t.Errorf("%d keys a minute later, want only the one in use", n)
	}
}

func TestLimiterForgetsOnlyFullBuckets(t *testing.T) {
	l := newKeyedLimiter(2)
	now := time.Unix(1_800_000_000, 0)
	l.allow("a", now)
	now = now.Add(50 * time.Second)
	granted := 0
	for range 3 {
		if l.allow("b", now) {
			granted++
		}
	}
	if granted != 2 {
		t.Fatalf("b got %d requests, want 2", granted)
	}
	// The sweep a minute after the first request must not give b a fresh allowance.
	if now = now.Add(11 * time.Second); l.allow("b", now) {
		t.Error("the sweep reset a bucket that was in use")
	}
}

func TestClientKey(t *testing.T) {
	var log bytes.Buffer
	s := &server{Deps: Deps{
		Logger:         slog.New(slog.NewTextHandler(&log, nil)),
		TrustedProxies: []netip.Prefix{netip.MustParsePrefix("172.16.0.0/12")},
	}}
	key := func(remote, forwarded string) string {
		r := httptest.NewRequest(http.MethodPost, "/", nil)
		r.RemoteAddr = remote
		if forwarded != "" {
			r.Header.Set("X-Forwarded-For", forwarded)
		}
		return s.clientKey(r)
	}
	for _, tc := range []struct{ name, remote, forwarded, want string }{
		{"IPv4", "203.0.113.7:1000", "", "203.0.113.7"},
		{"IPv6 counts by /64", "[2001:db8:1:2:aaaa::1]:1000", "", "2001:db8:1:2::/64"},
		{"another address of the same /64", "[2001:db8:1:2:bbbb::9]:1000", "", "2001:db8:1:2::/64"},
		{"IPv4 in IPv6 form", "[::ffff:203.0.113.7]:1000", "", "203.0.113.7"},
		{"through the proxy", "172.18.0.4:1000", "198.51.100.1, 203.0.113.7", "203.0.113.7"},
		{"through the proxy, IPv6", "172.18.0.4:1000", "2001:db8:1:2::5", "2001:db8:1:2::/64"},
		{"a client on the home network", "172.18.0.4:1000", "192.168.1.20", "192.168.1.20"},
		{"a header from an untrusted peer is ignored", "203.0.113.7:1000", "198.51.100.1", "203.0.113.7"},
	} {
		if got := key(tc.remote, tc.forwarded); got != tc.want {
			t.Errorf("%s: %q, want %q", tc.name, got, tc.want)
		}
	}
	if log.Len() != 0 {
		t.Errorf("unexpected warning: %s", &log)
	}

	// A proxy on a private network that is not listed: everybody shares its key; say so, once.
	if key("192.168.96.3:1000", "203.0.113.7") != "192.168.96.3" || key("192.168.96.3:1000", "198.51.100.1") != "192.168.96.3" {
		t.Error("an unlisted proxy must not be believed")
	}
	if n := strings.Count(log.String(), "BT_TRUSTED_PROXIES"); n != 1 {
		t.Errorf("warned %d times, want once: %s", n, &log)
	}
}
