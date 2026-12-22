// Added only to the disposable build tree. This exposes the upstream
// PostgreSQL token transition for a separately labeled in-process control.
package postgres

import (
	"errors"
	rl "github.com/faustbrian/go-rate-limit/v4"
	"sync"
)

type ReplayState struct {
	mu   sync.Mutex
	rows [3]map[uint32]*persistedState
}

func (s *ReplayState) Try(keys [3]uint32, req [3]rl.Request) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	var staged [3]persistedState
	for j, k := range keys {
		if s.rows[j] == nil {
			s.rows[j] = make(map[uint32]*persistedState)
		}
		var snapshot *persistedState
		if old := s.rows[j][k]; old != nil {
			staged[j] = *old // TokenBucket has no mutable lease data.
			snapshot = &staged[j]
		}
		next, d, err := mutateState(snapshot, req[j])
		if errors.Is(err, rl.ErrRejected) {
			return false
		}
		if err != nil {
			panic(err)
		}
		if !d.Allowed {
			panic("contradictory transition")
		}
		if snapshot == nil {
			staged[j] = *next
		}
	}
	for j, k := range keys {
		if s.rows[j][k] == nil {
			s.rows[j][k] = new(persistedState)
		}
		*s.rows[j][k] = staged[j]
	}
	return true
}
