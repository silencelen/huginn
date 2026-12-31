// Package console is `huginn console`: the interactive terminal for huginn
// core. Bare `huginn` opens it in an interactive terminal; every `huginn <verb>`
// keeps working as before (docs/design/console.md).
package console

import (
	"context"
	"fmt"

	tea "github.com/charmbracelet/bubbletea"
)

// Run opens the console and returns when the person quits.
func Run(o Options) error {
	if o.Home == "" {
		o.Home = homeDir()
	}
	// Ask the terminal for its background now, before the program owns the
	// terminal and would swallow the answer: bubbletea's own init did this for
	// every command, so huginn's copy leaves it to the console
	// (third_party/bubbletea/HUGINN-PATCH.md).
	o.ground = terminalGround()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	m := newModel(ctx, o)
	p := tea.NewProgram(m, m.onScreen()...)
	if _, err := p.Run(); err != nil {
		return fmt.Errorf("console: %w", err)
	}
	return nil
}

// onScreen is how the console uses the terminal: all of it, and where nothing
// but the buddy has moved in a line, only the cells that are new (patch).
func onScreen() []tea.ProgramOption {
	return []tea.ProgramOption{tea.WithAltScreen(), tea.WithLineDiff(patch)}
}

// onScreen is the same, and has the model told which of its frames are there.
func (m *model) onScreen() []tea.ProgramOption {
	m.frames = &tea.Frames{}
	return append(onScreen(), tea.WithFrames(m.frames))
}
