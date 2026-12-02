package tray

import (
	"strconv"

	"github.com/silencelen/huginn/core/internal/traystate"
)

// toastScript drives WinRT through PowerShell. A script FILE, and the toast XML
// in another file, so no text from a notice is ever on a command line (a quote
// in a session name cannot become a syntax error or an injection). Used on
// Windows only; here so its tests run everywhere.
//
// ExpireSec > 0 sets the toast's ExpirationTime: Windows takes the toast down
// then, whether or not this process is still there to withdraw it.
const toastScript = `param(
  [Parameter(Mandatory=$true)][string]$Action,
  [string]$Aumid,
  [string]$XmlPath,
  [string]$Tag,
  [string]$Group = 'huginn',
  [int]$ExpireSec = 0
)
$ErrorActionPreference = 'Stop'
try {
  [void][Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType=WindowsRuntime]
  [void][Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom, ContentType=WindowsRuntime]
  switch ($Action) {
    'show' {
      $xml = New-Object Windows.Data.Xml.Dom.XmlDocument
      $xml.LoadXml([IO.File]::ReadAllText($XmlPath, [Text.Encoding]::UTF8))
      $toast = New-Object Windows.UI.Notifications.ToastNotification $xml
      $toast.Tag = $Tag
      $toast.Group = $Group
      if ($ExpireSec -gt 0) { $toast.ExpirationTime = [DateTimeOffset]::Now.AddSeconds($ExpireSec) }
      [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier($Aumid).Show($toast)
    }
    'remove' { [Windows.UI.Notifications.ToastNotificationManager]::History.Remove($Tag, $Group, $Aumid) }
    default { exit 2 }
  }
  exit 0
} catch { exit 1 }
`

// toastExpiry is the toast script's -ExpireSec for a notice: its Expire, or
// nothing when it has none.
func toastExpiry(n traystate.Notice) []string {
	if n.Expire <= 0 {
		return nil
	}
	return []string{"-ExpireSec", strconv.Itoa(n.Expire)}
}
