package httpapi

import (
	"net"
	"net/http"
	"net/netip"
	"strings"
	"sync"
	"time"

	"golang.org/x/time/rate"
)

// RateLimits are requests per minute; zero disables a limit.
type RateLimits struct {
	LoginPerIPAndEmail int
	LoginPerIP         int
	RefreshPerIP       int
	RedeemPerIP        int
	PasswordPerUser    int
}

// DefaultRateLimits are the values documented in docs/API.md §8.
var DefaultRateLimits = RateLimits{
	LoginPerIPAndEmail: 5, LoginPerIP: 20, RefreshPerIP: 30, RedeemPerIP: 5, PasswordPerUser: 5,
}

// keyedLimiter is an in-memory token bucket per key. State is per process, which is
// acceptable for the single-instance deployment this server is designed for. Its memory is
// bounded: keys must be short (hash anything a client can make long), idle ones are dropped
// every minute, and there are never more than limiterMaxKeys.
type keyedLimiter struct {
	perMinute int
	mu        sync.Mutex
	buckets   map[string]*bucket
	swept     time.Time
}

type bucket struct {
	lim  *rate.Limiter
	seen time.Time
}

const (
	limiterMaxKeys = 10000
	// A bucket is full again after a minute, so forgetting one that idle changes nothing.
	limiterIdle = time.Minute
)

func newKeyedLimiter(perMinute int) *keyedLimiter {
	return &keyedLimiter{perMinute: perMinute, buckets: map[string]*bucket{}}
}

func (l *keyedLimiter) allow(key string, now time.Time) bool {
	if l.perMinute <= 0 {
		return true
	}
	l.mu.Lock()
	defer l.mu.Unlock()
	if now.Sub(l.swept) >= limiterIdle {
		for k, b := range l.buckets {
			if now.Sub(b.seen) >= limiterIdle {
				delete(l.buckets, k)
			}
		}
		l.swept = now
	}
	b, ok := l.buckets[key]
	if !ok {
		if len(l.buckets) >= limiterMaxKeys {
			// Forget any one of them. Refusing new keys instead would let a flood of
			// addresses lock everybody else out.
			for k := range l.buckets {
				delete(l.buckets, k)
				break
			}
		}
		b = &bucket{lim: rate.NewLimiter(rate.Limit(float64(l.perMinute)/60), l.perMinute)}
		l.buckets[key] = b
	}
	b.seen = now
	return b.lim.AllowN(now, 1)
}

// clientKey identifies the caller for the per-address limits: the IPv4 address, or the /64
// network of an IPv6 one, because a single customer normally controls a whole /64.
func (s *server) clientKey(r *http.Request) string {
	host := clientIP(r, s.TrustedProxies)
	s.warnAboutUnknownProxy(r)
	addr, err := netip.ParseAddr(host)
	if err != nil {
		return host
	}
	addr = addr.Unmap().WithZone("")
	if addr.Is4() {
		return addr.String()
	}
	network, err := addr.Prefix(64)
	if err != nil {
		return host
	}
	return network.String()
}

// warnAboutUnknownProxy logs once when a neighbour on a private network forwards requests
// but is not trusted: then every client counts as that neighbour.
func (s *server) warnAboutUnknownProxy(r *http.Request) {
	if r.Header.Get("X-Forwarded-For") == "" {
		return
	}
	peer, err := netip.ParseAddrPort(r.RemoteAddr)
	if err != nil {
		return
	}
	addr := peer.Addr().Unmap()
	if (addr.IsPrivate() || addr.IsLoopback()) && !isTrusted(addr, s.TrustedProxies) {
		s.proxyWarning.Do(func() {
			s.Logger.Warn("requests come through a proxy that BT_TRUSTED_PROXIES does not list: all clients share one rate limit")
		})
	}
}

// clientIP returns the peer address, or the right-most X-Forwarded-For entry that is not
// a trusted proxy when the peer itself is one.
func clientIP(r *http.Request, trusted []netip.Prefix) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	peer, err := netip.ParseAddr(host)
	if err != nil || !isTrusted(peer, trusted) {
		return host
	}
	hops := strings.Split(strings.Join(r.Header.Values("X-Forwarded-For"), ","), ",")
	for i := len(hops) - 1; i >= 0; i-- {
		addr, err := netip.ParseAddr(strings.TrimSpace(hops[i]))
		if err != nil {
			break
		}
		if !isTrusted(addr, trusted) {
			return addr.String()
		}
	}
	return host
}

func isTrusted(addr netip.Addr, trusted []netip.Prefix) bool {
	addr = addr.Unmap()
	for _, p := range trusted {
		if p.Contains(addr) {
			return true
		}
	}
	return false
}
