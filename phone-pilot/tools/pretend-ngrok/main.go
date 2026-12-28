// A pretend ngrok server for tests. It takes the agent's connection on one port, gives it an address, and passes on
// everything that arrives on a second port, which plays the public address.
package main

import (
	"encoding/binary"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"sync"
	"time"

	"crypto/tls"

	"golang.ngrok.com/muxado/v2"
)

type agent struct {
	sess muxado.TypedStreamSession
	bind string
}

var (
	mu      sync.Mutex
	current *agent
	conns   = map[net.Conn]bool{}
	refuse  string
)

func main() {
	agentAddr := flag.String("agent", "0.0.0.0:8443", "where agents connect")
	public := flag.String("public", "0.0.0.0:8080", "plays the public address")
	control := flag.String("control", "127.0.0.1:8099", "one letter per connection: k = cut all agents, r = refuse, n = normal")
	url := flag.String("url", "http://10.0.2.2:8080", "the public address to report")
	cert := flag.String("cert", "server.pem", "")
	key := flag.String("key", "server.key", "")
	flag.Parse()
	pair, err := tls.LoadX509KeyPair(*cert, *key)
	if err != nil {
		log.Fatal(err)
	}
	go servePublic(*public)
	go serveControl(*control, url)
	l, err := tls.Listen("tcp", *agentAddr, &tls.Config{Certificates: []tls.Certificate{pair}})
	if err != nil {
		log.Fatal(err)
	}
	log.Print("ready")
	for {
		c, err := l.Accept()
		if err != nil {
			log.Fatal(err)
		}
		go serveAgent(c, url)
	}
}

func serveControl(addr string, url *string) {
	l, err := net.Listen("tcp", addr)
	if err != nil {
		log.Fatal(err)
	}
	for {
		c, err := l.Accept()
		if err != nil {
			return
		}
		b := make([]byte, 200)
		n, _ := c.Read(b)
		cmd := string(b[:n])
		mu.Lock()
		switch cmd[0] {
		case 'k':
			for a := range conns {
				a.Close()
			}
		case 'r':
			refuse = "The authtoken you specified does not look like a proper ngrok authtoken.\r\nYour authtoken: x\r\n\r\nERR_NGROK_105\r\n"
		case 'b':
			refuse = "Your account is limited to 1 simultaneous ngrok agent sessions.\r\n\r\nERR_NGROK_108\r\n"
		case 'n':
			refuse = ""
		case 'u':
			*url = cmd[1:]
		}
		mu.Unlock()
		log.Printf("control %q", cmd)
		c.Close()
	}
}

func serveAgent(c net.Conn, url *string) {
	log.Printf("agent %s connected", c.RemoteAddr())
	began := time.Now()
	if err := c.(*tls.Conn).Handshake(); err != nil {
		log.Printf("agent %s: no TLS after %v: %v", c.RemoteAddr(), time.Since(began).Round(time.Millisecond), err)
		c.Close()
		return
	}
	log.Printf("agent %s: TLS after %v", c.RemoteAddr(), time.Since(began).Round(time.Millisecond))
	mu.Lock()
	conns[c] = true
	mu.Unlock()
	defer func() {
		mu.Lock()
		delete(conns, c)
		mu.Unlock()
		c.Close()
	}()
	typed := muxado.NewTypedStreamSession(muxado.Server(c, nil))
	heart := muxado.NewHeartbeat(typed, func(d time.Duration, timeout bool) {
		if timeout {
			log.Printf("agent %s: no heartbeat", c.RemoteAddr())
			c.Close()
		}
	}, muxado.NewHeartbeatConfig())
	heart.Start()
	me := &agent{sess: heart}
	for {
		s, err := heart.AcceptTypedStream()
		if err != nil {
			log.Printf("agent %s gone: %v", c.RemoteAddr(), err)
			mu.Lock()
			if current == me {
				current = nil
			}
			mu.Unlock()
			return
		}
		go func() {
			var req map[string]any
			if err := json.NewDecoder(s).Decode(&req); err != nil {
				log.Printf("bad request: %v", err)
				return
			}
			var resp any
			mu.Lock()
			no := refuse
			address := *url
			mu.Unlock()
			switch s.StreamType() {
			case 0:
				extra, _ := req["Extra"].(map[string]any)
				log.Printf("auth: client %v os %v/%v agent %q token of %d characters", extra["ClientType"], extra["OS"], extra["Arch"], extra["UserAgent"], len(fmt.Sprint(extra["Authtoken"])))
				resp = map[string]any{"Version": "3", "ClientId": "client1", "Error": no, "Extra": map[string]any{
					"Version": "pretend", "Region": "us", "Cookie": "c", "AccountName": "Test", "SessionDuration": 0,
					"PlanName": "Free", "Banner": "", "DeprecationWarning": nil, "ConnectAddresses": nil}}
			case 1:
				b, _ := json.Marshal(req)
				log.Printf("bind: %s", b)
				id := fmt.Sprint(req["Id"])
				if id == "" || id == "<nil>" {
					id = "bind1"
				}
				me.bind = id
				resp = map[string]any{"Id": id, "URL": address, "Proto": req["Proto"], "Opts": req["Opts"], "Error": "", "Extra": map[string]any{"Token": ""}}
				mu.Lock()
				current = me
				mu.Unlock()
			case 2:
				log.Printf("unbind: %v", req["Id"])
				resp = map[string]any{"Error": "", "Extra": nil}
			case 8:
				resp = map[string]any{"Region": "us"}
			default:
				log.Printf("unknown request %d", s.StreamType())
				resp = map[string]any{"Error": ""}
			}
			b, _ := json.Marshal(resp)
			s.Write(b)
			s.Close()
		}()
	}
}

func servePublic(addr string) {
	l, err := net.Listen("tcp", addr)
	if err != nil {
		log.Fatal(err)
	}
	for {
		c, err := l.Accept()
		if err != nil {
			return
		}
		go func() {
			defer c.Close()
			mu.Lock()
			a := current
			mu.Unlock()
			if a == nil {
				io.WriteString(c, "HTTP/1.1 404 Not Found\r\nngrok-error-code: ERR_NGROK_3200\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
				return
			}
			s, err := a.sess.OpenTypedStream(3)
			if err != nil {
				log.Printf("proxy: %v", err)
				return
			}
			defer s.Close()
			head, _ := json.Marshal(map[string]any{"Id": a.bind, "ClientAddr": c.RemoteAddr().String(), "Proto": "https", "EdgeType": "0", "PassthroughTLS": false})
			binary.Write(s, binary.LittleEndian, int64(len(head)))
			s.Write(head)
			done := make(chan bool, 2)
			go func() { io.Copy(s, c); s.CloseWrite(); done <- true }()
			go func() { io.Copy(c, s); done <- true }()
			<-done
		}()
	}
}
