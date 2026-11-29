package daemon

import (
	"context"
	"net/http"
	"time"

	"github.com/silencelen/huginn/core/internal/appd"
	"github.com/silencelen/huginn/core/internal/ipc"
	"github.com/silencelen/huginn/core/internal/pairlink"
)

// POST /core/pair-phone: a one-time pairing code for a phone, from the daemon
// this core is paired with (the pairing contract). The desktop's Settings
// draws the QR from `qr.rows`; `huginn pair-phone` prints the same answer in a
// terminal. The token never appears in it: the phone redeems the code.

// PairPhoneView is the answer: the checked mint answer with its hosts, and
// the link's QR (quiet zone included) as rows of '0'/'1'.
type PairPhoneView struct {
	appd.PairCode
	QR pairlink.QR `json:"qr"`
}

// notPairedText is the refusal of a core with no daemon to ask.
const notPairedText = "this computer's huginn core is not paired with a server yet: pair it first with huginn core pair --url <https://host:8787>"

func (d *Daemon) pairPhoneHandlers(mux *http.ServeMux) {
	mux.HandleFunc("POST /core/pair-phone", func(w http.ResponseWriter, r *http.Request) {
		cfg, _, err := d.st.Load()
		if err != nil {
			ipc.WriteJSON(w, 500, map[string]string{"error": err.Error()})
			return
		}
		api := d.apiClient()
		// Paired = an address AND a token, as /core/status says; checked before
		// the client is asked anything, so an unpaired core sends nothing.
		if cfg.Appd.URL == "" || !d.hasToken() || api == nil {
			ipc.WriteJSON(w, http.StatusConflict, map[string]any{"error": notPairedText, "notPaired": true})
			return
		}
		// Every address this core dials the daemon on, as the client holds them
		// (normalised: an http:// book entry is dialled as https://).
		var known []string
		for _, h := range api.Routes() {
			known = append(known, h.URL)
		}
		ctx, cancel := context.WithTimeout(r.Context(), 30*time.Second)
		defer cancel()
		pc, err := api.MintPairCode(ctx, known)
		if err != nil {
			ipc.WriteJSON(w, http.StatusBadGateway, map[string]string{"error": err.Error()})
			return
		}
		q, err := pairlink.Encode(pc.Link)
		if err != nil {
			ipc.WriteJSON(w, 500, map[string]string{"error": "drawing the QR: " + err.Error()})
			return
		}
		if d.logf != nil { // the code itself is never logged
			d.logf("pair: phone pairing code minted (expires %s)", time.Unix(pc.ExpiresAt, 0).Format(time.RFC3339))
		}
		ipc.WriteJSON(w, 200, PairPhoneView{PairCode: pc, QR: q})
	})
}
