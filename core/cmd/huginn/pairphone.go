package main

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/pairlink"
)

const pairPhoneUsage = `usage: huginn pair-phone [--json]
  A one-time code that pairs the Huginn app on a phone with the server this
  computer's core is paired with. Scan the QR in the app (Connect > Scan QR
  code), or paste the link. The code works once, for 10 minutes.
  --json   print the code, its expiry, the fingerprint, the link and the hosts`

// pairPhone is `huginn pair-phone [--json]`: the core mints the code
// (POST /core/pair-phone) and this prints it. Only the fields it knows are
// printed, and the QR is drawn here from the link after the link is read, so a
// core's answer cannot put anything else on the terminal.
func pairPhone(args []string, stdout, stderr io.Writer) int {
	asJSON := false
	for _, a := range args {
		switch a {
		case "--json":
			asJSON = true
		case "-h", "--help", "help":
			fmt.Fprintln(stdout, pairPhoneUsage)
			return 0
		default:
			fmt.Fprintln(stderr, pairPhoneUsage)
			return 2
		}
	}
	var pc appd.PairCode
	status, err := call(http.MethodPost, "/core/pair-phone", nil, &pc)
	switch {
	case status == 0 && err != nil:
		fmt.Fprintln(stderr, "huginn pair-phone: huginn core is not running ("+err.Error()+"): start it with huginn core start")
		return 1
	case status == http.StatusConflict && strings.Contains(err.Error(), "not paired"):
		fmt.Fprintln(stderr, "huginn pair-phone: this computer's huginn core is not paired with a server yet. Pair it first:")
		fmt.Fprintln(stderr, "  huginn core pair --url <https://host:8787>")
		return 1
	case err != nil:
		fmt.Fprintln(stderr, "huginn pair-phone: "+err.Error())
		return 1
	}
	l, err := pairlink.Parse(pc.Link)
	if err != nil || l.Code != pc.Code || l.FP != pc.FP {
		fmt.Fprintln(stderr, "huginn pair-phone: huginn core answered something that is not a pairing link; nothing to show (update huginn: huginn core update)")
		return 1
	}
	pc.Hosts = l.Hosts() // what the phone will be told, read from the link itself
	if asJSON {
		b, _ := json.MarshalIndent(pc, "", "  ")
		fmt.Fprintln(stdout, string(b))
		return 0
	}
	q, err := pairlink.Encode(pc.Link)
	if err != nil {
		fmt.Fprintln(stderr, "huginn pair-phone: drawing the QR: "+err.Error())
		return 1
	}
	fmt.Fprintln(stdout)
	fmt.Fprint(stdout, q.HalfBlocks())
	fmt.Fprintln(stdout)
	fmt.Fprintln(stdout, "  Scan it in the Huginn app on the phone: Connect > Scan QR code.")
	fmt.Fprintln(stdout, "  code:        "+pairlink.GroupCode(pc.Code))
	fmt.Fprintln(stdout, "  hosts:       "+strings.Join(pc.Hosts, ", "))
	fmt.Fprintln(stdout, "  certificate: "+pc.FP[:4]+" "+pc.FP[4:8]+" (the phone shows the same before it connects)")
	fmt.Fprintln(stdout, "  "+expiresIn(pc.ExpiresAt, time.Now())+"; it works once.")
	fmt.Fprintln(stdout, "  Or paste the link in the app: "+pc.Link)
	return 0
}

// expiresIn is "expires in N min", rounded up, from now.
func expiresIn(at int64, now time.Time) string {
	left := time.Unix(at, 0).Sub(now)
	if left <= 0 {
		return "expired already"
	}
	return fmt.Sprintf("expires in %d min", int((left+time.Minute-time.Second)/time.Minute))
}
