# What has the keyboard of Claude Code in place of the session's message box

`tmux capture-pane -p -e` of Claude Code 2.1.355 in a neutral folder, 100x40 and 52x34. Each says who reads what is typed there (`lib/typing.js` `viewUp`):

| files | what it is |
|---|---|
| `agents-*` | the agents view (left arrow in an empty box). Its box starts a NEW session with what is typed there. With its keys shown, with text in the box, while one answers or renames there, and in a low window |
| `helper-*` | a helper's own view (chosen in the list under the box). Its box writes to that helper: dim `Message @…` while it is empty, and in the list the one that is shown is filled. With half a message in that box: with nine helpers, of which five fit, and in low windows, which show none of them, nor the list at all where a status line of one row or two (`printf`) stands over the mode; and in vim mode |
| `transcript-*` | the transcript view (ctrl+o), at rest, at work, after a search, with its keys shown, and in windows of 34 to 46 columns, in which not all of its row fits. `-found-`: with a search in it that found something, which its row says at its right edge |
| `panel-*` | a panel with no message box, by the key that closes it in its last rows: `/config`, `/theme`, `/rewind`, `/export`, `/add-dir`, the search in the history, a background command |
| `own-*` | the session's own box, for the difference: with the list under it that has the keyboard (what is typed then goes into the box), also one of nine helpers, its keys shown, a shell command or a `/` begun, the background commands chosen under it, a status line that reads like a row of the list, also as the second of two, and low windows with two helpers at work, with a status line and in vim mode |
