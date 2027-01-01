# The apps

Huginn has two graphical apps, and they show the same things in the same way:

- **The desktop app**, for Windows and Linux. It is a window on top of huginn core, which holds
  the connection to your server, the token, the tray icon and the notifications. Install it with
  the client: [Install the clients](../install/clients.md).
- **The Android app**, which pairs with the server directly:
  [Install the Android app](../install/android.md).

Both talk to `huginn-appd` on your server over HTTPS. Nothing runs in the apps themselves: every
session and chat runs on the server, and closing an app never stops one.

## Sessions

The Sessions list shows every tmux session on the server, the same list `huginn ls` prints. Each
row carries a state, the session's title, how much of its context window is used, and its last
activity: its last message or tool call, not the last time its screen redrew.

| State | Meaning |
|---|---|
| working | Claude Code is running a turn. |
| needs you | A question or permission prompt is on screen, waiting for an answer. Or Claude Code stopped the session over its sign-in, mostly after an account switch, and its row says so; see [Saved logins and switching](usage-limits.md#saved-logins-and-switching). |
| waiting | Claude Code is idle, ready for your next message. |
| shell | No Claude Code is running in the session, only a shell. |

**New session** starts Claude Code on the server in its working directory. A session's menu
renames it, wraps it up, archives it or kills it; see [Sessions](sessions.md). Sessions that
belong to a project are grouped under Projects instead; see [Projects](projects.md).

Open a session to see three tabs.

<p>
  <img src="../../assets/screenshots/android-conversation.jpg" alt="The Android app's Conversation tab: the user's request, Claude's thinking, and Read, Edit and Bash tool cards, with Running the test suite above" width="280">
  &nbsp;
  <img src="../../assets/screenshots/android-screen.jpg" alt="The Android app's Screen tab: the live pane with Claude Code asking whether to run npm run build, and a row of keys a phone keyboard lacks" width="280">
</p>

### Conversation

The default tab, built from the session's own Claude Code transcript rather than from the screen:
your messages, Claude's answers, its thinking, each tool call folded together with its result,
and the output of subagents and workflows. Code blocks, commands and diffs are syntax
highlighted. When a session fans out to subagents, a picker above the conversation lets you
follow any one of them.

Long blocks fold: a paste, a message from another session, a subagent's report and the summary
Claude Code writes after compacting each show as a card with a label and its first line. Tap or
click one to open it.

- **Sending.** Type in the composer and send. If a question or dialog is on screen, your message
  waits until it is answered, then goes in.
- **Control bar.** Model, effort and permission mode. These send the same `/model` and `/effort`
  commands and the same Shift+Tab you would type, and read the current values back from the
  transcript.
- **Suggestions.** At the end of a turn a few suggested next messages may appear above the
  composer. Tapping one fills the composer; it never sends.
- **Drafts.** An unsent message stays in its composer across navigation and restarts, per session
  and per chat.

### Screen

The live tmux pane, for what only a terminal can do: watching progress, answering a dialog,
typing.

- **Sized to your device.** While **Live typing** is on, the server resizes the session's window
  to fit your screen, so Claude Code re-wraps to it. Only watching the Screen tab resizes nothing.
  The window keeps the size as long as you type live there, and gets its own back when you leave
  (or after 90 seconds without a word from the app). One device at a time.
- **A terminal is attached.** The pane keeps that terminal's size, and the view says so.
  **Fit anyway** resizes it, which shrinks the other person's window.
- **Sending to a shell.** Where Claude Code has ended and you are at the shell's prompt, a line you
  send here runs there as a command. A message with files does not, nor does anything you send from
  the Conversation tab or before the pane shows that prompt: those are for Claude, and you are told
  that it is not running. Nor does a line that you send while a command runs, or a password is asked
  for: type that with **Live** on. Lines that you send one after the other run one after the other.
  When the connection breaks in the middle of one, you are told which line it was, and that it may
  be at the prompt already. As long as it stands there, no other line is typed behind it: that one
  comes back to the box.
- **Typing.** Turn on **Live** to send keystrokes as you type. On Android a key row adds what a
  phone keyboard lacks: Esc, Shift+Tab, Tab, the arrows, Ctrl+C, Ctrl+D, Ctrl+L, Ctrl+R, Page Up
  and Page Down.

### Overview

What the run has done and spent (tokens and an estimated cost), your own goals and notes for the
session, and whether it picks itself back up after a usage limit. See
[Usage limits](usage-limits.md).

## Questions become a card

When Claude Code stops to ask (a permission prompt, a question with options, a plan to approve),
the server receives the request itself through Claude Code's own hook, and the Conversation tab
shows it as a compact card: every part of a multi-part question in turn, options with their
explanations and previews, a multi-select as a checklist, an **Other…** line, **Yes** /
**Always allow** / **No** (with a note for Claude) for a permission, the plan text with **Yes** /
**No, tell Claude what to change** for a plan. The answer reaches Claude Code the way its own
dialog would deliver it, and the dialog closes by itself. See
[Questions from the apps](sessions.md#questions-from-the-apps) for what each kind shows.

When there is no request behind a dialog (an older server, or a dialog Claude Code draws without
a hook), the Conversation tab shows a one-line bar that takes you to the Screen tab, where every
dialog can be answered by hand. Nothing is drawn over the Screen tab itself.

Every answer carries a fingerprint of the request it was offered for, and the server refuses it
if that request is gone or has changed — answered in a terminal, from another device, or replaced
by a different question. A stale tap can never answer something you did not see. The same check
protects the answer buttons on Android notifications; see [Notifications](notifications.md).

## Chats

A chat is a Claude Code conversation that runs headless on the server, without a tmux session.
Start one with **New chat** and pick **Ask** (read, search and the web; nothing that changes
anything) or **Act** (also runs commands and edits files). The answer streams in as it is
written. Closing the app, locking the phone or losing the network does not stop it; reopen the
chat to catch up. Messages you send while it is still answering are queued and sent when it
finishes. See [Chats](chats.md) for the modes, models and where chats run.

## Attachments

The attach button in any composer (chats and sessions alike) takes:

- **Android:** the camera, the photo library, or any file.
- **Desktop:** a file picker, a paste from the clipboard, or files dragged onto the window.

You can attach several at once. Nothing is refused for its type.

- **Photos and images** are converted to JPEG, at most 2048 pixels on the long edge, before they
  are uploaded, so Claude Code can read them. On Android this includes camera formats such as
  HEIC; the desktop app converts the image formats it can decode and sends any other file as it
  is.
- **The upload** goes to the server and is stored in `/var/lib/huginn-appd/uploads` under a name
  the server chooses. The limit is 128 MB per file, set by the server; the apps add none of their
  own.
- **The message** carries the file's path. Claude reads images, PDFs and text files directly. For
  anything else (an archive, a database, a backup file) it is told to inspect the file with shell
  tools, which needs an Act chat or a session.
- **Retention.** Files other than images are deleted after 7 days (set with
  `HUGINN_APPD_UPLOAD_KEEP_DAYS`). Images are kept, because they back the thumbnails in chat
  history, until you delete them from that directory.

**Share to Huginn (Android).** Share text or an image from any app to Huginn and choose where it
goes: a new chat, a session, or an existing chat. It is added to that composer's draft and never
sent on its own.

## The Android app

- **Tabs:** Chats, Sessions, Rounds and Status, and Garden where the server has [a
  buddy](#the-buddy), with Settings behind the gear. Status shows the server's health, your plan's
  usage windows and when they reset, and token use today and this week. See [Rounds](rounds.md).
- **Notifications** that carry a waiting question as answer buttons, so you can answer from the
  lock screen. See [Notifications](notifications.md).
- **Widgets:** *Huginn sessions* (who needs you, what is working, a quick way to start a chat),
  *Ask huginn* (type a question and it becomes a chat) and *Huginn buddy* (see
  [The buddy](#the-buddy)).
- **Dictation:** the microphone in the composer turns speech into text.
- **Wide screens** (tablets, unfolded phones) show the list beside the open chat or session.

## The desktop app

The desktop app runs on huginn core and cannot work without it. If huginn core is not set up or
not running, the window offers the one button that fixes it.

<img src="../../assets/screenshots/desktop-session.png" alt="The desktop app: the session list, and one session open on its conversation with tool calls while it runs the test suite" width="760">

- **The tray icon is huginn core's.** Its menu has **Open Huginn**, the sessions that need you
  (one click opens each), what is working, **Close to tray**, **Quit Huginn** and **Hide this
  icon**. A hidden icon comes back at your next sign-in, or from **Settings > Appearance &
  behaviour > Tray icon**.
- **Close to tray** (on by default) hides the window when you close it; **Open Huginn** brings it
  back. With the tray icon hidden, closing the window quits the app. huginn core keeps running
  either way.
- **Light or dark** is as your computer is set, and changes when it changes. To have it one way always, or to make the
  text larger, open **Settings > Appearance & behaviour**. The Screen tab and the garden stay dark.
- **Ctrl+K** opens the palette: find any chat, session, page, project or app by name, jump to a
  Settings section, or start a new chat.
- **The rail** on the left holds Chats, Sessions, Projects, Rounds, Devices, Apps, Pages, Status
  and Settings. Projects and Apps appear when your server has any. Pages are your own notes, which
  a message can carry along. A dot beside an icon says that something there works or needs you, a cross that something
  has failed.
- **Right-click** any row for every action on it; Ctrl+click and Shift+click select several. A
  session row's **Open in terminal** attaches a terminal to it through the `huginn` command; see
  [Sessions](sessions.md#from-the-desktop-app).
- **Updates.** The app checks the project's GitHub releases when it starts and every four hours,
  downloads a newer build and verifies its checksum, then says so: a card at the top of the
  session and chat lists with **Install and restart**, **Later** and **Don't remind me**, a dot on
  Settings and a row in the tray menu. **Settings > Updates & diagnostics** offers **Install and
  restart** too; nothing restarts on its own. A `.deb` or Arch package needs root to install, so
  the app never asks for a password: it shows the `sudo apt install …` or `sudo pacman -U …`
  command for the file it downloaded. `huginn desktop install` switches Linux to the per-user
  build, which updates itself.

### Keyboard

Press **F1** for the full list.

| Keys | Action |
|---|---|
| Enter / Shift+Enter | Send / new line |
| Ctrl+K | Find a chat or session |
| Ctrl+1 / 2 / 3 | Chats / Sessions / Status |
| Ctrl+N / Ctrl+Shift+N | New Ask chat / new Act chat |
| Ctrl+, | Settings |
| Ctrl+P | Pages |
| Ctrl+Shift+P | Show the open page beside the conversation |
| Ctrl+Shift+J / Ctrl+Shift+K | Projects / Apps (when the server has them) |
| Alt+Up / Alt+Down | Previous / next in the list, even while typing |
| Ctrl+B | Hide or show the list pane |
| Ctrl+[ / Ctrl+] / Ctrl+\ | Narrower / wider / reset the list pane |
| Ctrl++ / Ctrl+- / Ctrl+0 | Larger / smaller text / back to the usual size, even while typing. In the garden they bring the garden closer |
| Esc | Back to the list |
| Ctrl+Shift+H | Hide to the tray |
| Tab / Shift+Tab | Next / previous control |
| Ctrl+Tab | Type a tab character into the message |

### First-run setup

The first time it opens, the desktop app shows **Set up huginn on this computer**. Each step
checks itself against the real thing (the server's answer, the enrolment, a notification you
saw) and says what it found. You can skip any step and come back with **Settings > Host &
sign-in > Run setup again**. Setup configures huginn core, not the app: the app keeps no address
or token of its own.

| Step | What it does |
|---|---|
| huginn's address | The server's IP address or name, for example `192.168.1.20`; `https://` and the port are added for you. More addresses (a VPN one, say) go in **Settings > Host** later. |
| huginn's token | Paste the token; on the server, `sudo cat /etc/huginn-appd/token` prints it. **Connect** hands it to huginn core, which proves the server's certificate against it and keeps it. |
| Claude on this computer | Finds `claude` here and checks that it starts. Only needed if Huginn may run work on this computer. |
| Let Huginn work here | Enrols this computer as a device and sets what Huginn may do on it. Nothing listens on a port: huginn core asks the server for work. See [Devices](devices.md). |
| Local AI on this computer | Experimental. Shows the full plan before anything downloads; a long download can finish in the background while setup goes on. See [Local AI](local-ai.md). |
| Notifications | Sends a test notification and asks whether it appeared. |
| Open at sign-in | huginn core's tray already starts at sign-in; this opens the window too. |

If the installer already paired huginn core, the first two steps say so and need nothing typed.

## The buddy

A server can have a small creature of its own, the same one in both apps. It begins as an egg: a raven
brings the first one, and sets it down under your chats. Nothing runs for it until you press **Hatch
it**. Over about three months it grows up and lays an egg of its own. Each time it has grown there is a
small party in its garden. The egg rests there for about a day, and the old one tells it what the family
has made. Then you can hatch it: the old one gives its child a name, takes it to the family's tree, and
climbs up to live there.

It feels what your server is doing: a prompt that waits, how much gets done, how much of your plan is
left, the time of day, and when you come and go. It worries with you while tests fail, and hops when
they pass. It gets tired as your five hours run out, and sleeps when nothing is left of them. It sees
counts and kinds of these, never a name or a word of your work. Now and then it says something. Its
words, and what it makes from a treat, come from Claude and use a little of your plan, or of the
server's API key when it is set to use that.

- **On the desktop** it lives under the list. Press it to pet it, and what you can do with it rises over
  the list in soap bubbles: play with it, give it a treat, dress it, look at its things, poke it, keep it
  quiet, or go to its garden. A right-click does the same. Point at it to read how it is, and why. Whether
  it goes for walks, speaks, or is there at all is in the **Settings**.
- **On Android** it looks over the bar of tabs, or over the foot of the list on a wide screen. Tap it
  to open its meadow, where you pet it and find the same things. On a wide screen its garden is in the
  other half until you open a chat or a session there. From then on the buddy is under the list again, and
  now and then walks over to the message box beside it and back. The *Huginn buddy* widget shows it on
  the home screen, and is updated about every half hour. Tap it there and it is glad; tap it once more
  while it is, and its garden opens. A notification can tell you that its egg can hatch, that it has made
  something by itself, or that it has an idea. When a session waits for you, the buddy stands in that
  notification as well, and its sign says how many do.
- **When you pet it** it purrs, and the next time it hums the beginning of the last tune it wrote. A
  phone that is muted stays silent.
- **Stroke it with a finger** and it is glad for as long as you do. On a phone you feel it purr in your
  hand, unless the phone's own vibration for touch is off.
- **It wears what you pick.** Once it is a fledgling it has a bow and a scarf, and it gets more as it
  grows older. All of it hangs on a line in its garden, beside the family's tree: press something there,
  and it comes and puts that on. **Clothes** in its bubbles does the same from anywhere. On a special day
  it has the hat for that, and a helmet while something is wrong on the server.
- **It comes out while it is awake**, along the edge of the message box: when a prompt has waited for ten
  minutes, when nobody has touched it for four hours, and about once an hour for a stroll. The
  conversation ends a little higher meanwhile, so it never covers what you are reading. A press sends
  it home, and on Android opens its meadow. With your system's animations turned off it stays in its
  place.
- **It can go out onto your desktop**, on Windows and on Linux with X11, once you have said yes to it: while
  you work in another program it comes along the taskbar when something waits for you, and a press on it
  opens that. While you can see all of Huginn's window it tells you in there instead. Now and then it
  strolls there too, sits on the window you are using, and runs after the pointer when you pet it; it sees
  where your windows are, never what is in them.
- **A treat** lets it make something: a picture, a tune, a few lines, a postcard. A larger treat uses
  more of your plan, and the app says so before you give it.
- **It gets a birth certificate.** It comes up by itself where you opened the egg, once you have nothing else
  open and are not typing: a sheet of paper with a picture of its first day, its name, how rare it is, what each
  part of it is and how rare that is, what it is like, as lights between two words, and what it loves. One with a
  parent has that beside it, with what it has from it, what is back from an earlier one of the family, and what is
  new there. You find it again among its things, and that of each old one where it sits in the garden, and can
  save or share it as a picture.
- **Its garden** is one of the tabs on Android, and on the desktop's rail. Walk along it with a
  finger, the wheel or the arrow keys, and the buddy comes along. At one end stand its silo and the
  family's tree, where those before it sit: tap one to see who it was, and to read the letter it left
  for its child. What the buddy makes is kept in houses, and each is built for the first work that
  belongs in it: a library, an art museum, a music hall, a travel museum. Something new it carries there
  itself, and a flag is up on that house until you have seen it. Go in: what is new in there glows until
  you have looked at it. Tap a work to see it closely: it is large then, and the garden behind it is dark.
  A book slides out of its shelf when you point at it, and a click reads it. With a finger, the first tap
  brings it out and the second one reads it. The arrow keys, or a finger that pushes it aside, go on to
  the next work. A house and its room are small and cozy at first, larger with the fifth work, and like a
  palace from the tenth. When a room is full, the oldest works move up its ladder into the attic.
- **Press the buddy in its garden** to pet it, and what you can do with it comes up round it in soap
  bubbles: **Play**, **Treat**, **Clothes**, **Its things** and **More**. A press on one brings the next
  ones, with **Back** as the first. They go when you press beside them, when you walk on, or by
  themselves after a while. The arrow keys, Enter and Escape do the same as a hand. What the buddy says
  and asks is in a bubble over its head, and how it is, and why, stands under it when you point at it.
  When it asks something and you are elsewhere, you see its face at the edge of the garden: press that,
  and you are with it.
- **It builds at home, too.** Little by little it makes a vegetable patch, where something new grows in
  every season, and a lookout, which it climbs on clear evenings to look at the stars. Tap one of them to
  read how it is coming along, or play with the buddy as always: it goes back to what it was at after that.
- **It goes on trips.** From home the land goes on through the woods and the mountains to the sea, where
  it has a tent, a cabin and a hut. Now and then it ties up its bundle and walks to one of them, and stays
  for a few days, a week at most. It waits a day for you to see it off, and to be there when it comes
  home. Out there it sits by the fire, fishes, builds a castle, paints, looks for things, and looks at the
  stars. It has its toys with it, too. In the evening it plays one of its own tunes on its guitar: press
  that to hear it. The busier your server, the more wind there is for its kite. By the sea it surfs in
  summer, and in the mountains it skis in winter. At night it sleeps in its bed there: go in and see. The
  garden opens where the buddy is, and when it is far away its face at the edge takes you to it, or a
  small house there back home. It comes back with something it found, which stands in its garden from
  then on, and with a story. What it made there is the one small thing it makes by itself that week, so
  a trip takes no more of your plan than staying at home.
- **You can hear where it is:** the sea, the wind in the mountains, the woods at night, its fire, a stone
  on the water, and its steps in the snow. That is only while you are in its garden, and not while
  something else plays on a phone. **Has sounds** on the buddy's sheet turns it off.
- **Take something of it with you.** The camera in the corner of its garden takes a picture of what you
  see there, with the buddy's name under it, to save or to share. **Its book** has everything it has
  made, and its diary, bound as a PDF. Press the buddy in its garden, and then **Its things**; those in
  the family's tree have theirs as well. On Android its land can be your wallpaper, with its seasons and
  its hours: press the buddy, then **More** and **Its land**. Android takes it away when you force the app
  to stop, or when the app crashes twice within a few seconds: then choose it there again.
  Where its land is the picture of your locked screen, the buddy comes up to the glass while something
  waits for you, and knocks. It also does so for a notification that you have snoozed, or that Android
  hides in lockdown: no app is told of either.
- **Play with it in its garden.** At home, press its ball, or throw it yourself, and it brings that back.
  Hold on to the buddy to pick it up, and put it down where you like: that is its place for as long as you
  are there. **Play** has both, and hide and seek. On a trip there are other games: hold the string of
  its kite, roast something sweet over the fire, skip stones on the water, or show it where to dig for a
  treasure. Which of these there are depends on the place and the season. None of this uses your plan.
- **It finds a name for you** when you have been with it for a few days, from when you come and what you
  do with it. It greets you by that name, and it stands at the top of its diary.
- **A flower grows in the garden for every day**, and opens when that day is over: yellow for a busy
  one, blue for one like most, white for a quiet one, red for a stormy one, purple for a special one, or
  one with a feast or a hatch. Tap one to read what there was that day. Bees come by when there is a lot
  to do, and butterflies and a snail when there is not.
- **It keeps your hours.** It goes to bed an hour after you have gone, from nine in the evening on. Stay
  up with it for five minutes, and it lights its lantern for you. In the morning it gets up with you.
  Its garden gets dark when the sun goes down where your server is, after half an hour of red sky.
- **Some evenings Huginn looks in.** Once it is dark the old raven comes flying with its lantern and sits
  down on a roof, and it and the buddy tell each other about the day. Press Huginn to read what they said.
- **The family does things together.** Some evenings an old one climbs down from the tree and tells of a
  day out of its diary, and on Sunday afternoons the old ones play music with the buddy in front of the
  music hall. When something large is done, a project you archive or a very long day, it has three rockets
  in the garden, and lights them for you once it is dark.
- **When you are away** for three days it sleeps, and jumps for joy when you are back. After five days it
  goes on a journey, and a sign stands at its place. It comes home when you do, with a postcard for its
  travel museum: that is the one small thing it makes by itself that week.
- **Some days are special.** On the day you met there is a cake, and the old ones come down for it. On
  the longest night of the year it lights its lanterns, and New Year begins with fireworks. Valentine's
  Day, St. Patrick's Day, Easter, Halloween and Christmas have something of their own in the garden, and
  the whole family dresses up. In the time zones of the United States there are its national holidays too.
- **It has a mind of its own.** Once a day, when it is in its bed, it thinks the day over, in one small
  call on your Claude plan. It gets a favorite place and pastime, learns some of its ways from its
  parent, and now and then finds something, such as a lantern or a bench, that it puts up in the garden.
  In the garden, a cloud over its head shows what is on its mind. When something comes in between by day,
  such as rain in your town, or you, after some hours, it thinks again what it does now. Those are up to
  three more small calls a day.
- **Its nature has a say** in what it does: a brave one jumps into the puddles while it rains, and a shy
  one stays under the oak. After noon it sometimes takes a nap, and then it may not feel like playing.
- **Its diary** has a line for each of those days. It is among **Its things**.
- **Sometimes it has an idea** of what it would like to make, and asks you: **Go on**, which is the same
  as giving it a treat, or **Not now**. Something as small as a snack it may also make without asking,
  once a week at most, and only from your plan.
- **An apple tree** was planted in the garden on the day you met. It grows with the years, and after ten
  of them it has apples.
- **The garden has your season**, with blossom, leaves or snow. Pick a town under **Its town** on the
  buddy's sheet, and it has the light there as well, and the weather, which your server gets from
  Open-Meteo, a free service. The mill turns, boats sail off the coast, and there are fireflies in the woods
  on summer nights. The moon is the one that is outside, and on the nights that have many of them, as in the
  middle of August, you see shooting stars. A storm means that the server can't keep up: everything on it
  has waited for its processor, its disk or its memory for minutes. Fog means that its disk is nearly full.
- **It puts on a helmet** for as long as one of these lasts, but not over its sleep at night. The line
  under its name says which of them it is.
- **It is out in any weather its town has.** When it rains there it takes its umbrella, or looks out of a
  window of its library, and jumps into the puddles once that is over; in winter it builds a snowman when
  there is snow, and skates on the pond in the woods when there is ice. Lightning never comes from the
  town: a storm is there only when something is wrong on the server.

How it lives with you is on one sheet of paper: whether it is on this device at all, whether it comes out
of its place, whether you hear it, and its town. Press the buddy, then **More** and **How we live**, or
go to **Settings > Buddy**. What is off for now, whatever you have set, says why there: before its egg
has hatched it goes nowhere, and while animations are off on the device it takes no walks. Hidden on one
device, with its garden, it lives on everywhere else; the way back is in the settings.
`HUGINN_BUDDY=0` turns it off for the whole server; see [Server
configuration](../reference/server-config.md).

## Settings worth knowing

Settings is grouped into the same sections in both apps, with a search box. Some rows exist on
only one of them.

| Section | Setting | What it does |
|---|---|---|
| Host & sign-in | Routes (Android), Host (desktop) | The addresses that reach your server, tried in order, up to eight. **Switch automatically** moves to the next one that answers. On the desktop these live in huginn core. |
| Host & sign-in | Token | The access token. On the desktop, huginn core keeps it. |
| Host & sign-in | Saved accounts, Add an account | The Claude accounts signed in on the server, which one is in use, and how usable each is. Signing out signs out the whole server. |
| Usage & headroom | All rows | Warnings, model step-down and auto-resume around plan limits. See [Usage limits](usage-limits.md). |
| Chats & sessions | Quick actions | What **Explain**, **Execute** and **Ask in a new chat** put into the message box when you select text. |
| Chats & sessions | Wrap up | What Huginn writes to a session that is asked to wrap up, and whether it then ends by itself (set on the server). |
| Notifications | All rows | See [Notifications](notifications.md). |
| Buddy | Lives in this window, Lives in this app | Shows or hides the server's buddy and its garden on this device. The section is there when the server has a buddy. |
| Buddy | Goes for walks (desktop), Looks into conversations (Android) | Whether it comes out along the message box, or stays in its place. |
| Buddy | Comes out on the desktop (desktop) | Whether it comes out onto your desktop while you work in another program. Off until you say yes. It sees where windows are, never what is in them. In a screen you share from another app, others see it too, and what it says. Not on Wayland, which tells no program where the windows are. |
| Buddy | Tells you who waits (desktop) | Whether it tells you there what waits for you, in the place of notifications (see [Notifications](notifications.md#on-a-computer)). |
| Buddy | Shows its words (desktop) | Whether what the buddy says is shown beside it. |
| Buddy | Has sounds | Whether it is heard: its purr and its tune when you pet it, its garden while you are in it, on a computer two notes when it tells you who waits, and elsewhere in the app a touch, an egg that hatches, and Huginn coming. |
| Buddy | Calls you (Android) | Whether it tells you that its egg can hatch, that it has made something by itself, or that it has an idea. Not while notifications are off on the phone, for Huginn or for the buddy alone. |
| Buddy | Its town | The town whose light and weather the buddy's garden has, the same in every app. |
| Devices | Let Huginn work here, What it may do, Go on working while locked (desktop) | Whether and how Huginn may run work on this computer. See [Devices](devices.md). |
| Privacy & security | Lock the app (Android) | Asks for your screen lock before showing Huginn and hides it from the recents preview. |
| Privacy & security | Remove this computer's access (desktop) | Unenrols this computer and unpairs huginn core. Nothing on the server is deleted. |
| Appearance & behaviour | Theme | Light, dark, or as this computer or phone is set, which is how it starts. |
| Appearance & behaviour | Text size (desktop) | How large everything in the window is written, from 85 % to 150 %. A phone has Android's own setting for that. |
| Appearance & behaviour | Close to tray, Tray icon, Open at sign-in (desktop) | How the window and the tray icon behave, and whether the window opens at sign-in. |
| Appearance & behaviour | Terminal text size (Android) | Text size in the Screen tab. |
| Appearance & behaviour | Terminal (desktop) | Which terminal **Open in terminal** starts: Auto, or one of the terminals found on this computer. |
| Updates & diagnostics | Check for updates | Looks for a newer build and installs it when you say so. |
| Updates & diagnostics | Tell me when an update is ready (desktop) | Whether a verified update is announced on the lists, the rail and the tray menu. |
| Updates & diagnostics | Copy diagnostics | Puts the app's version, connection, notification delivery and recent log on the clipboard, without the token. |
