package auth

import (
	"context"
	"errors"
	"testing"
)

func TestHashingWaitsForASlot(t *testing.T) {
	s := &Service{hashSlots: make(chan struct{}, 1)}
	s.hashSlots <- struct{}{} // somebody else is hashing
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := s.hash(ctx, "a-long-enough-password"); !errors.Is(err, context.Canceled) {
		t.Errorf("a client that went away: %v", err)
	}
	<-s.hashSlots
	hash, err := s.hash(context.Background(), "a-long-enough-password")
	if err != nil {
		t.Fatal(err)
	}
	if ok, err := s.verify(context.Background(), hash, "a-long-enough-password"); !ok || err != nil {
		t.Errorf("verify = %v, %v", ok, err)
	}
	if len(s.hashSlots) != 0 {
		t.Error("a slot was not given back")
	}
}
