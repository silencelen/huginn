# bubbletea v1.3.10, patched for huginn

A copy of github.com/charmbracelet/bubbletea v1.3.10 (MIT, see LICENSE), wired
in by the `replace` in core/go.mod, with FIVE changes: its `tea_init.go` is left
out, it has two more options, `WithLineDiff` and `WithFrames`, it says the column
again beside signs of an unsure width, and it knows lines that have wrapping off.

## No query of the terminal at start

`tea_init.go`'s `init()` calls `lipgloss.HasDarkBackground()`, which makes termenv
put the terminal in raw mode, write an OSC 11 background query plus a cursor
report request, and read the answer from the terminal (up to 5 s,
termenv.OSCTimeout). Because huginn is one binary, the console's packages are
linked into every command, so EVERY `huginn ...` on a terminal did this at
startup: a round trip per command over ssh, a 5 s stall in a terminal that
does not answer, and keystrokes typed ahead (the "uninstall" answer to `huginn
uninstall`'s prompt) eaten as if they were the reply.

The query exists so a Bubble Tea program does not hang waiting for an answer
after it has taken the terminal. huginn makes the same call in
internal/console.Run, just before the program starts, so the console keeps that
protection and nothing else pays for it. Upstream says the workaround goes in
v2; drop this copy when the console moves to v2.

## `WithLineDiff`

The renderer writes every line that has changed whole. The buddy moves a few
times a second beside the console's words, so each of its steps would write all
the lines it stands in again, words and all, and the terminal is often at the
other end of a phone's network. With this option the program says itself how a
line that is on the screen becomes the new one (`patch` in
internal/console/buddy_sheet.go), or that it is to be written whole. Without it
nothing is different.

It is the option in options.go, a field in tea.go that `Run` hands to the
renderer, and a field and a block in `flush` in standard_renderer.go; each is
marked `huginn`.

## `WithFrames`

A key may answer a question only once the terminal has the whole of it
(internal/console/seen.go), and a frame that `View` has returned is not written
yet: the renderer comes to it when its turn is, on a busy machine late. This
option counts the frames that the renderer is given and says up to which one the
terminal has them. Without it nothing is different.

It is the option and its type in options.go, a field in tea.go that `Run` hands to
the renderer, and a field and one line each in `write` and `flush` in
standard_renderer.go; each is marked `huginn`. The test is
TestALateRendererMakesNothingRead in internal/console/seen_test.go.

## Signs of an unsure width

How many columns an emoji has is not the same in every terminal: one that is
joined of several (a family, a flag, a skin tone), a keycap, one that U+FE0F makes
a picture, and with older tables most of the others. Whatever follows such a sign
would then stand beside where the program thinks it does, and stay there when it
is moved on. So the renderer says the column again around each of them
(`inColumns` in columns.go): the cells the sign has by our count are cleared, the
sign is written, and the next one begins where they end, over whatever the
terminal has put there. Where a sign could reach the window's edge, wrapping is
off while it is written. A line without such a sign is written as before, byte
for byte.

It is the file columns.go and its two calls in `flush` in standard_renderer.go.
core/internal/console/columns_test.go has the tests.

## Lines that have wrapping off

A terminal can be set to draw ambiguous characters two columns wide, blocks among
them, and nothing tells the program. The lines with the buddy in them would go
over the window's edge there. So they have wrapping off for as long as they are
(`inRow` in internal/console/buddy_sheet.go), and `inColumns` leaves it off in
them. Other lines still wrap on such a terminal, and that moves the screen, so
pieces of the buddy can come to stand where the renderer does not know of any.
So it writes every line once, also those that have not changed, when the lines
with wrapping off go, or say it more or less often than before (once and twice by
turns, as the console does for each new picture or place of the buddy).

It is `unwrapped` in columns.go and four places in `flush` in
standard_renderer.go, marked `huginn`. core/internal/console/buddy_wide_test.go has
the tests.

## To refresh

Copy the new version's non-test .go files, go.mod and LICENSE here, delete
tea_init.go, keep columns.go, put its calls and `WithLineDiff` back in, and update
the version in this file and in core/go.mod.
