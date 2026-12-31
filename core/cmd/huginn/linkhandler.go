package main

import (
	"bytes"
	"os"
	"strings"
)

// dropLinkHandler takes huginn-desktop-kt.desktop out of what opens huginn://
// links in a mimeapps.list, and nothing else: installing the app put it there
// (xdg-mime default), and xdg-mime cannot take it back. A file that is a link is
// left alone, and one with nothing left in it goes.
func dropLinkHandler(file string) (bool, error) {
	fi, err := os.Lstat(file)
	if err != nil || !fi.Mode().IsRegular() {
		if os.IsNotExist(err) {
			err = nil
		}
		return false, err
	}
	b, err := os.ReadFile(file)
	if err != nil {
		return false, err
	}
	hit := false
	var out strings.Builder
	for _, line := range strings.SplitAfter(string(b), "\n") {
		key, value, ok := strings.Cut(line, "=")
		if !ok || strings.TrimSpace(key) != "x-scheme-handler/huginn" {
			out.WriteString(line)
			continue
		}
		var left []string
		ours := false
		for _, app := range strings.Split(strings.TrimSpace(value), ";") {
			switch app = strings.TrimSpace(app); app {
			case "":
			case "huginn-desktop-kt.desktop":
				ours = true
			default:
				left = append(left, app)
			}
		}
		hit = hit || ours
		switch {
		case !ours:
			out.WriteString(line)
		case len(left) > 0:
			out.WriteString(key + "=" + strings.Join(left, ";") + ";" + line[len(strings.TrimRight(line, "\r\n")):])
		}
	}
	if !hit {
		return false, nil
	}
	if len(bytes.TrimSpace([]byte(out.String()))) == 0 {
		return true, os.Remove(file)
	}
	next := file + ".huginn-new"
	f, err := os.OpenFile(next, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o600)
	if err != nil {
		return false, err
	}
	_, err = f.WriteString(out.String())
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err == nil {
		err = os.Chmod(next, fi.Mode().Perm())
	}
	if err == nil {
		err = os.Rename(next, file)
	}
	if err != nil {
		os.Remove(next)
	}
	return err == nil, err
}
