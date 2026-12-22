// Binary replay worker for Admission Bench 0.2. See SPEC.md.
package main

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	pg "github.com/faustbrian/go-rate-limit/postgres/v4"
	rl "github.com/faustbrian/go-rate-limit/v4"
	"github.com/jackc/pgx/v5/pgxpool"
	"io"
	"net"
	"os"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

type event struct {
	t    int64
	u, a uint32
}
type run struct {
	policy       [3]rl.Policy
	prefix, args string
	state        pg.ReplayState
}

var ctx = context.Background()
var db *rl.StrictService
var pool *pgxpool.Pool
var pass, sha string

func must(e error) {
	if e != nil {
		panic(e)
	}
}
func id() string { var b [12]byte; _, e := rand.Read(b[:]); must(e); return hex.EncodeToString(b[:]) }
func initPG() {
	cfg, e := pgxpool.ParseConfig("host=127.0.0.1 port=" + os.Getenv("AB_PG") + " user=bench dbname=postgres sslmode=disable")
	must(e)
	cfg.ConnConfig.Password = pass
	schema := "ab_" + id()
	pool, e = pgxpool.NewWithConfig(ctx, cfg)
	must(e)
	_, e = pool.Exec(ctx, "CREATE SCHEMA "+schema)
	must(e)
	pool.Close()
	cfg.ConnConfig.RuntimeParams["search_path"] = schema
	pool, e = pgxpool.NewWithConfig(ctx, cfg)
	must(e)
	for _, sql := range []string{pg.SchemaMigration().Up, pg.AtomicSchemaMigration().Up} {
		_, e = pool.Exec(ctx, sql)
		must(e)
	}
	store, e := pg.NewStrict(pool, pg.StrictOptions{Options: pg.Options{Timeout: 15 * time.Second, LockTimeout: 10 * time.Second, Clock: pg.ClientClock}, RollbackTimeout: 5 * time.Second})
	must(e)
	db, e = rl.NewStrictService(store)
	must(e)
}
func (r *run) goCall(x event, i int) bool {
	keys := [3]uint32{0, x.u, x.a}
	var req [3]rl.Request
	for j, k := range keys {
		req[j] = rl.Request{Policy: r.policy[j], Now: time.UnixMicro(1000000 + x.t).UTC(), Cost: 1}
		if db != nil {
			key, e := rl.SubjectKey("bench", "id", r.prefix+strconv.Itoa(int(k)))
			must(e)
			req[j].Key = key
		}
	}
	if db == nil {
		return r.state.Try(keys, req)
	}
	result, e := db.AdmitAtomicBatch(ctx, rl.AtomicBatchRequest{CommandID: r.prefix + strconv.Itoa(i), Requests: req[:]})
	if errors.Is(e, rl.ErrRejected) && !result.Allowed {
		return false
	}
	must(e)
	if !result.Allowed {
		panic("contradictory receipt")
	}
	return true
}

type redisConn struct {
	net.Conn
	rd *bufio.Reader
	wr *bufio.Writer
}

func (c *redisConn) line() string {
	s, e := c.rd.ReadString('\n')
	must(e)
	if strings.HasPrefix(s, "-") {
		panic(s)
	}
	return strings.TrimSuffix(s, "\r\n")
}
func connect() *redisConn {
	sock, e := net.DialTimeout("tcp", "127.0.0.1:"+os.Getenv("AB_REDIS"), 5*time.Second)
	must(e)
	c := &redisConn{sock, bufio.NewReaderSize(sock, 65536), bufio.NewWriterSize(sock, 65536)}
	must(c.SetDeadline(time.Now().Add(10 * time.Minute)))
	_, e = fmt.Fprintf(c.wr, "AUTH %s\r\n", pass)
	must(e)
	must(c.wr.Flush())
	if c.line() != "+OK" {
		panic("auth")
	}
	return c
}
func loadScript() {
	code, e := os.ReadFile("admit.lua")
	must(e)
	c := connect()
	defer c.Close()
	_, e = fmt.Fprintf(c.wr, "*3\r\n$6\r\nSCRIPT\r\n$4\r\nLOAD\r\n$%d\r\n%s\r\n", len(code), code)
	must(e)
	must(c.wr.Flush())
	if c.line() != "$40" {
		panic("SCRIPT LOAD")
	}
	sha = c.line()
}
func (r *run) pipeline(c *redisConn, xs []event, answers []byte) {
	pre := "EVALSHA " + sha + " 3 " + r.prefix + "s " + r.prefix + "u"
	for start := 0; start < len(xs); start += 512 {
		end := min(start+512, len(xs))
		for _, x := range xs[start:end] {
			b := c.wr.AvailableBuffer()
			b = append(b, pre...)
			b = strconv.AppendUint(b, uint64(x.u), 10)
			b = append(b, ' ')
			b = append(b, r.prefix...)
			b = append(b, 'a')
			b = strconv.AppendUint(b, uint64(x.a), 10)
			b = append(b, ' ')
			b = strconv.AppendInt(b, x.t, 10)
			b = append(b, r.args...)
			_, e := c.wr.Write(b)
			must(e)
		}
		must(c.wr.Flush())
		for i := start; i < end; i++ {
			switch c.line() {
			case ":1":
				answers[i] = 1
			case ":0":
				answers[i] = 0
			default:
				panic("invalid redis reply")
			}
		}
	}
}
func main() {
	mode := os.Args[1]
	if mode != "go-transition" {
		data, e := os.ReadFile(os.Getenv("AB_DIR") + "/password")
		must(e)
		pass = strings.TrimSpace(string(data))
	}
	switch mode {
	case "go-pg":
		initPG()
		defer pool.Close()
	case "redis":
		loadScript()
	case "go-transition":
	default:
		panic(mode)
	}
	in := bufio.NewReaderSize(os.Stdin, 1<<20)
	out := bufio.NewWriterSize(os.Stdout, 1<<20)
	for {
		var hdr [8]uint32
		if e := binary.Read(in, binary.BigEndian, &hdr); e == io.EOF {
			return
		} else {
			must(e)
		}
		n, w := int(hdr[6]), int(hdr[7])
		if n < 1 || n > 10000000 || w > min(n, 8) {
			panic("bad frame")
		}
		r := &run{prefix: id() + "."}
		for j := 0; j < 3; j++ {
			rate, burst := int64(hdr[j*2]), int64(hdr[j*2+1])
			if rate < 1 || 1000000000%rate != 0 || burst < 1 || burst > 1000000 {
				panic("bad policy")
			}
			step := 1000000000 / rate
			r.args += fmt.Sprintf(" %d %d", step, burst)
			if mode != "redis" {
				p, e := rl.NewPolicy(rl.PolicySpec{ID: []string{"service", "tenant", "account"}[j], Revision: "v1", Algorithm: rl.TokenBucket,
					Capacity: 1, Burst: uint64(burst - 1), Period: time.Duration(step) * time.Microsecond, MaxCost: 1, FailureMode: rl.FailClosed, Consistency: rl.ConsistencyStrong})
				must(e)
				r.policy[j] = p
			}
		}
		r.args += "\r\n"
		xs := make([]event, n)
		ans := make([]byte, n)
		var b [16]byte
		for i := range xs {
			_, e := io.ReadFull(in, b[:])
			must(e)
			x := event{int64(binary.BigEndian.Uint64(b[:])), binary.BigEndian.Uint32(b[8:]), binary.BigEndian.Uint32(b[12:])}
			if x.t < 0 || x.t > 1000000000000000 || (i > 0 && (x.t < xs[i-1].t || i < w && x.t != xs[0].t)) {
				panic("bad time")
			}
			xs[i] = x
		}
		seq := atomic.Uint32{}
		begin, end := make([]uint32, w), make([]uint32, w)
		if w > 0 {
			var done, ready sync.WaitGroup
			ready.Add(w)
			done.Add(w)
			for i := 0; i < w; i++ {
				go func(i int) {
					defer done.Done()
					var c *redisConn
					if mode == "redis" {
						c = connect()
						defer c.Close()
					}
					ready.Done()
					ready.Wait()
					begin[i] = seq.Add(1)
					if c != nil {
						r.pipeline(c, xs[i:i+1], ans[i:i+1])
					} else if r.goCall(xs[i], i) {
						ans[i] = 1
					}
					end[i] = seq.Add(1)
				}(i)
			}
			done.Wait()
		}
		if mode == "redis" {
			c := connect()
			r.pipeline(c, xs[w:], ans[w:])
			c.Close()
		} else {
			for i := w; i < n; i++ {
				if r.goCall(xs[i], i) {
					ans[i] = 1
				}
			}
		}
		_, e := out.Write(ans)
		must(e)
		for i := 0; i < w; i++ {
			must(binary.Write(out, binary.BigEndian, begin[i]))
			must(binary.Write(out, binary.BigEndian, end[i]))
		}
		must(out.Flush())
	}
}
