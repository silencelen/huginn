package appd

import (
	"crypto/sha256"
	"encoding/hex"
	"regexp"
	"strings"
)

// The name of a device row. huginn-appd (lib/devices.js NAME_RE) refuses an
// enrolment whose name breaks this rule, so it is checked where a name is
// typed, and the sentence is the same everywhere (client/huginn-device too).

// DeviceNameRule is the rule in words.
const DeviceNameRule = "a device name has 1 to 40 letters (a-z), digits, spaces, dots, dashes or underscores, and starts with a letter or a digit"

var (
	deviceNameRE  = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9 ._-]{0,39}$`)
	deviceNameBad = regexp.MustCompile(`[^A-Za-z0-9 ._-]+`)
	letterLost    = regexp.MustCompile(`[^\x00-\x7F]`)
)

// DeviceNameOK is whether huginn takes name.
func DeviceNameOK(name string) bool {
	return deviceNameRE.MatchString(name) && !strings.Contains(name, "\n")
}

// SafeDeviceName is a name huginn takes, made from one it may refuse: every
// run of other characters is one dash. What the computer goes by while the
// stored name (or its host name) breaks the rule. A name that loses letters
// ends in six characters made from the whole of it: two computers called
// "ПК-АННА" and "ПК-ИВАН" were both "computer", and the apps showed one. The
// same name always gives the same stand-in (client/huginn-device's too).
func SafeDeviceName(name string) string {
	if n := strings.TrimSpace(name); DeviceNameOK(n) {
		return n
	}
	n := deviceNameBad.ReplaceAllString(name, "-")
	for strings.Contains(n, "--") || strings.Contains(n, "- -") {
		n = strings.ReplaceAll(strings.ReplaceAll(n, "- -", "-"), "--", "-")
	}
	n = strings.ReplaceAll(strings.ReplaceAll(n, " -", "-"), "- ", "-")
	n = strings.TrimLeft(n, " ._-")
	end := ""
	if letterLost.MatchString(name) {
		sum := sha256.Sum256([]byte(strings.TrimSpace(name)))
		end = "-" + hex.EncodeToString(sum[:3])
	}
	if len(n) > 40-len(end) {
		n = n[:40-len(end)]
	}
	if n = strings.TrimRight(n, " ._-"); n == "" {
		n = "computer"
	}
	return n + end
}
