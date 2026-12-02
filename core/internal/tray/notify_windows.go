//go:build windows

package tray

import (
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"

	"github.com/silencelen/huginn/core/internal/traystate"
)

// AUMID MUST equal the AppUserModelID on a Start Menu (or Startup) shortcut,
// or Windows drops every toast without an error. It is the desktop's
// (WindowsToastNotifier.AUMID / the NSIS installer), and `huginn core install`
// stamps the tray's own Startup shortcut with it too.
const AUMID = "com.silencelen.huginn.desktop-kt"

const group = "huginn"

// exitSignals: none on Windows, where the tray is ended as it always was.
var exitSignals []os.Signal

type toastNotifier struct {
	log    *log.Logger
	dir    string
	script string
}

// newNotifier: open (what a click does with the notice's URL) is not used
// here. A toast is activationType="protocol": the shell itself opens
// toastLaunch(URL) through the registered huginn:// handler, and this process
// is not in that path (it may not even be running when the toast is clicked).
func newNotifier(l *log.Logger, _ func(target string)) Notifier {
	dir := filepath.Join(os.Getenv("LOCALAPPDATA"), "huginn", "state", "toast")
	os.MkdirAll(dir, 0o700)
	script := filepath.Join(dir, "huginn-toast.ps1")
	os.WriteFile(script, []byte(toastScript), 0o600)
	return &toastNotifier{log: l, dir: dir, script: script}
}

// tagFor: a toast tag is limited to 64 characters; a key is not.
func tagFor(key string) string {
	h := sha256.Sum256([]byte(key))
	return hex.EncodeToString(h[:8])
}

func xmlEsc(s string) string {
	return strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", `"`, "&quot;", "'", "&apos;").Replace(s)
}

func (t *toastNotifier) run(args ...string) error {
	cmd := exec.Command("powershell.exe", append([]string{"-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", t.script}, args...)...)
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true}
	if out, err := cmd.CombinedOutput(); err != nil {
		return fmt.Errorf("toast %v: %v %s", args[:2], err, strings.TrimSpace(string(out)))
	}
	return nil
}

func (t *toastNotifier) Post(n traystate.Notice) error {
	var b strings.Builder
	// huginn:// only: the shell opens this verbatim on a click (see toastLaunch).
	launch := toastLaunch(n.URL)
	if n.Urgent {
		b.WriteString(`<toast activationType="protocol" launch="` + xmlEsc(launch) + `" scenario="reminder">`)
	} else {
		b.WriteString(`<toast activationType="protocol" launch="` + xmlEsc(launch) + `">`)
	}
	b.WriteString(`<visual><binding template="ToastGeneric"><text>` + xmlEsc(n.Title) + `</text><text>` + xmlEsc(n.Body) + `</text></binding></visual>`)
	if n.Urgent {
		// scenario=reminder needs an action to stay up; "Open" is the honest one.
		b.WriteString(`<actions><action content="Open" activationType="protocol" arguments="` + xmlEsc(launch) + `"/></actions>`)
	}
	b.WriteString(`</toast>`)
	f, err := os.CreateTemp(t.dir, "toast-*.xml")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	f.WriteString(b.String())
	f.Close()
	return t.run(append([]string{"-Action", "show", "-Aumid", AUMID, "-XmlPath", f.Name(), "-Tag", tagFor(n.Key), "-Group", group}, toastExpiry(n)...)...)
}

func (t *toastNotifier) Withdraw(key string) error {
	return t.run("-Action", "remove", "-Aumid", AUMID, "-Tag", tagFor(key), "-Group", group)
}

// CanDeliver: Windows shows a toast for an AUMID only when a Start Menu or
// Startup shortcut carries it (the core's Huginn.lnk, or the desktop app's
// Start Menu entry). Without one, Show succeeds and nothing appears.
func (t *toastNotifier) CanDeliver() bool {
	base := filepath.Join(os.Getenv("APPDATA"), "Microsoft", "Windows", "Start Menu", "Programs")
	for _, pat := range []string{
		filepath.Join(base, "Startup", "Huginn*.lnk"),
		filepath.Join(base, "Huginn*.lnk"),
		filepath.Join(base, "*", "Huginn*.lnk"),
	} {
		if m, _ := filepath.Glob(pat); len(m) > 0 {
			return true
		}
	}
	return false
}
