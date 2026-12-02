// Package traystate is the contract between the core (`huginn core run`, which
// watches appd and decides) and the tray role (`huginn core tray`, which shows):
// two event kinds on /core/events. Types only, so both sides agree by
// construction (docs/design/core.md §3.1).
package traystate

// Event names on /core/events.
const (
	EventTray   = "tray"   // a Summary: what the icon and menu show now
	EventNotice = "notice" // a Notice: post or withdraw one OS notification; never retained
	// EventCoreTray is {"attached": bool}: whether a tray role is attached. The
	// desktop GUI stands its own tray and notifier down while it is true.
	EventCoreTray = "coretray"
	// EventGUI is a GUI: whether the desktop app is attached, and its "Close
	// to tray" setting. The tray then carries the app's items (owner rule
	// 2026-10-17: one icon, one menu).
	EventGUI = "coregui"
	// EventGUICmd is a GUICmd for the desktop app, sent by the tray through
	// POST /core/gui. Never retained: a stored "quit" would close every app
	// that connects later.
	EventGUICmd = "gui.cmd"
	// EventTrayCmd is {"cmd":"hide"} for the tray, sent by the desktop app's
	// Settings switch through POST /core/tray. Never retained, for the same
	// reason as EventGUICmd.
	EventTrayCmd = "tray.cmd"
)

// GUI is the desktop app as the tray needs to know it.
type GUI struct {
	Attached    bool `json:"attached"`
	CloseToTray bool `json:"closeToTray"`
}

// GUI commands.
const (
	CmdOpen        = "open"        // bring the window up; URL, when set, is a huginn:// target
	CmdQuit        = "quit"        // quit the app (huginn core keeps running)
	CmdCloseToTray = "closeToTray" // set "Close to tray" to Value
)

// GUICmd is one command for the desktop app.
type GUICmd struct {
	Cmd   string `json:"cmd"`
	Value *bool  `json:"value,omitempty"`
	URL   string `json:"url,omitempty"`
}

// States of the icon, the brand's state ladder (BRAND.md §2).
const (
	Idle      = "idle"
	Working   = "working"
	Attention = "attention"
)

// Summary is everything the tray shows, decided by the core.
type Summary struct {
	State     string   `json:"state"`
	Tooltip   string   `json:"tooltip"`
	Attention []string `json:"attention"` // sessions waiting on an answer, capped for a menu
	Working   int      `json:"working"`
	Connected bool     `json:"connected"` // false: the core cannot reach huginn right now
	// Shares are the live screen shares (accepted, not ended), capped at
	// ShareCap: one "Stop sharing with <session>" row each. Absent while none
	// is live, and always from a daemon without screen shares.
	Shares []ShareRow `json:"shares,omitempty"`
}

// ShareRow is one live screen share as the tray's menu carries it. The row is
// bound to ID, never to its place in the list.
type ShareRow struct {
	ID      string `json:"id"`
	Session string `json:"session"` // already cleaned by the core for showing
}

// ShareCap is how many "Stop sharing" rows the menu carries. One open share
// per session: more than a few at once is not a menu any more.
const ShareCap = 3

// ShareKeyPrefix starts the key of every share-request notice ("share:<id>",
// one per share). The tray takes those down when it exits (no later tray
// knows their ids), and never posts one again while it is still up.
const ShareKeyPrefix = "share:"

// Notice is one OS notification to post or take down.
type Notice struct {
	Action string `json:"action"` // "post" | "withdraw"
	Key    string `json:"key"`    // stable per thing (a session, a chat): a re-post replaces, a withdraw removes
	Title  string `json:"title,omitempty"`
	Body   string `json:"body,omitempty"`
	Urgent bool   `json:"urgent,omitempty"` // "needs you": sound, stays up
	URL    string `json:"url,omitempty"`    // huginn://open?... opened on click
	// Expire: seconds after which the notice takes itself down, whoever is
	// left to withdraw it (0: it does not). A share request's notice lives as
	// long as the request does.
	Expire int `json:"expire,omitempty"`
}

// MenuCap is how many "needs you" rows the menu carries before it stops
// being a menu (the desktop's TrayModel.MENU_ATTENTION_CAP).
const MenuCap = 6
