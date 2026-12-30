package main

import (
	"bufio"
	"strings"
)

// askYes asks until it is answered: y, yes or Enter is a yes, n or no a no.
// Anything else is asked again, and a closed input is a no: what it is asked
// about is slow to get back.
func askYes(in *bufio.Reader, prompt, say func(string), question string) bool {
	for {
		prompt(question + " [Y/n] ")
		line, err := in.ReadString('\n')
		switch a := strings.ToLower(strings.TrimSpace(line)); {
		case a == "y", a == "yes", a == "" && err == nil:
			return true
		case a == "n", a == "no":
			return false
		}
		if err != nil {
			return false
		}
		say("Please answer y or n.")
	}
}
