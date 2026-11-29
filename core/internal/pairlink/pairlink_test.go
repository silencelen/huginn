package pairlink

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

// The pairing link vectors are shared with appd (JS) and the Kotlin core: the
// three parsers must agree on every case, or a link one side builds is a link
// another side refuses.

type vectorFile struct {
	MaxLength int      `json:"maxLength"`
	Valid     []vector `json:"valid"`
	Invalid   []vector `json:"invalid"`
}

type vector struct {
	Name  string   `json:"name"`
	Link  string   `json:"link"`
	Error string   `json:"error"`
	Code  string   `json:"code"`
	FP    string   `json:"fp"`
	URLs  []string `json:"urls"`
}

func loadVectors(t *testing.T) vectorFile {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "..", "shared", "pair-link-vectors.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f vectorFile
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if len(f.Valid) < 3 || len(f.Invalid) < 20 {
		t.Fatalf("only %d+%d vectors: the file was cut", len(f.Valid), len(f.Invalid))
	}
	return f
}

func TestVectorsMaxLengthIsTheContracts(t *testing.T) {
	if f := loadVectors(t); f.MaxLength != MaxLength || MaxLength != 400 {
		t.Fatalf("vectors say %d, the package %d, the contract 400", f.MaxLength, MaxLength)
	}
}

func TestParseAcceptsEveryValidVector(t *testing.T) {
	for _, v := range loadVectors(t).Valid {
		t.Run(v.Name, func(t *testing.T) {
			l, err := Parse(v.Link)
			if err != nil {
				t.Fatalf("refused a link the vectors accept: %v", err)
			}
			if l.Code != v.Code || l.FP != v.FP || !slices.Equal(l.URLs, v.URLs) {
				t.Fatalf("parsed %+v, want code %s fp %s urls %v", l, v.Code, v.FP, v.URLs)
			}
		})
	}
}

func TestParseRefusesEveryInvalidVector(t *testing.T) {
	for _, v := range loadVectors(t).Invalid {
		t.Run(v.Name, func(t *testing.T) {
			l, err := Parse(v.Link)
			if err == nil {
				t.Fatalf("parsed a link the vectors refuse: %+v", l)
			}
			switch v.Error {
			case "unsupported_version":
				if !errors.Is(err, ErrVersion) {
					t.Fatalf("want the update-Huginn refusal, got %v", err)
				}
			case "invalid":
				if errors.Is(err, ErrVersion) || !errors.Is(err, ErrInvalid) {
					t.Fatalf("want an invalid-link refusal, got %v", err)
				}
			default:
				t.Fatalf("vector error %q unknown", v.Error)
			}
		})
	}
}

func TestBuildThenParseRoundTripsEveryValidVector(t *testing.T) {
	for _, v := range loadVectors(t).Valid {
		t.Run(v.Name, func(t *testing.T) {
			s, err := Build(Link{Code: v.Code, FP: v.FP, URLs: v.URLs})
			if err != nil {
				t.Fatalf("Build refused the fields of a valid vector: %v", err)
			}
			l, err := Parse(s)
			if err != nil || l.Code != v.Code || l.FP != v.FP || !slices.Equal(l.URLs, v.URLs) {
				t.Fatalf("Build→Parse: %+v %v", l, err)
			}
		})
	}
}

// The canonical form is appd's too: a plain vector (v, c, fp, u in that
// order, nothing else) is exactly what Build writes.
func TestBuildWritesTheCanonicalForm(t *testing.T) {
	n := 0
	for _, v := range loadVectors(t).Valid {
		if !strings.HasPrefix(v.Link, Prefix+"v=1&c="+v.Code+"&fp=") || strings.Count(v.Link, "&") != 2+len(v.URLs) {
			continue
		}
		n++
		if s, _ := Build(Link{Code: v.Code, FP: v.FP, URLs: v.URLs}); s != v.Link {
			t.Fatalf("%s: Build gave\n%s\nthe vector is\n%s", v.Name, s, v.Link)
		}
	}
	if n == 0 {
		t.Fatal("no plain vector to hold Build to")
	}
}

func TestBuildRefusesALinkOverFourHundredCharacters(t *testing.T) {
	for _, v := range loadVectors(t).Valid {
		if len(v.Link) != MaxLength || len(v.URLs) >= MaxURLs {
			continue
		}
		s, err := Build(Link{Code: v.Code, FP: v.FP, URLs: append(slices.Clone(v.URLs), "https://h")})
		if err == nil || !errors.Is(err, ErrInvalid) || !strings.Contains(err.Error(), "400") {
			t.Fatalf("Build gave %d chars, %v", len(s), err)
		}
		return
	}
	t.Fatal("no 400-character vector to grow past the limit")
}

func TestBuildRefusesWhatParseRefuses(t *testing.T) {
	good := Link{Code: "7K3M9QXR2D5T8VWZ4HJN6PBC", FP: strings.Repeat("ab", 32), URLs: []string{"https://192.0.2.10:8787"}}
	if _, err := Build(good); err != nil {
		t.Fatal(err)
	}
	for name, l := range map[string]Link{
		"no urls":     {Code: good.Code, FP: good.FP},
		"five urls":   {Code: good.Code, FP: good.FP, URLs: []string{"https://a", "https://b", "https://c", "https://d", "https://e"}},
		"http url":    {Code: good.Code, FP: good.FP, URLs: []string{"http://192.0.2.10:8787"}},
		"short code":  {Code: good.Code[:23], FP: good.FP, URLs: good.URLs},
		"upper fp":    {Code: good.Code, FP: strings.ToUpper(good.FP), URLs: good.URLs},
		"url w/ user": {Code: good.Code, FP: good.FP, URLs: []string{"https://u@192.0.2.10"}},
		"url w/ amp":  {Code: good.Code, FP: good.FP, URLs: []string{"https://192.0.2.10&u=https://evil"}},
	} {
		if s, err := Build(l); err == nil {
			t.Errorf("%s: built %s", name, s)
		}
	}
}

func TestCodeGrouping(t *testing.T) {
	if g := GroupCode("7k3m9qxr2d5t8vwz4hjn6pbc"); g != "7K3M-9QXR-2D5T-8VWZ-4HJN-6PBC" {
		t.Fatalf("grouped %q", g)
	}
	if c, ok := NormalizeCode("7k3m-9qxr-2d5t-8vwz-4hjn-6pbc"); !ok || c != "7K3M9QXR2D5T8VWZ4HJN6PBC" {
		t.Fatalf("normalised %q %v", c, ok)
	}
	if _, ok := NormalizeCode("7K3M9QXR2D5T8VWZ4HJN6PBO"); ok {
		t.Fatal("O is not Crockford base32")
	}
}

func TestHostsAreTheAddressesWithoutTheScheme(t *testing.T) {
	l := Link{URLs: []string{"https://192.0.2.10:8787", "https://[2001:db8::1]:8787", "https://huginn.example.com/"}}
	if h := l.Hosts(); !slices.Equal(h, []string{"192.0.2.10:8787", "[2001:db8::1]:8787", "huginn.example.com"}) {
		t.Fatalf("hosts %v", h)
	}
}

func TestValidRoute(t *testing.T) {
	for u, want := range map[string]bool{
		"https://192.0.2.10:8787":        true,
		"https://huginn.example.com":     true,
		"https://[2001:db8::1]:8787":     true,
		"http://192.0.2.10:8787":         false,
		"https://192.0.2.10:8787/":       true, // one trailing slash, as appd allows
		"https://192.0.2.10:8787//":      false,
		"https://-bad.example.com":       false,
		"https://a..b":                   false,
		"https://192.0.2.10:8787 ":       false,
		"https://xn--bcher-kva.example":  true,
		"https://192.0.2.10:65535":       true,
		"https://192.0.2.10:65536":       false,
		"https://192.0.2.10:08787":       true,
		"https://192.0.2.1\x00:8787":     false,
		"https://[::ffff:192.0.2.1]:443": true,
	} {
		if got := ValidRoute(u) == nil; got != want {
			t.Errorf("%q: valid=%v want %v", u, got, want)
		}
	}
}

// Parse reads the link exactly as given, as appd's and the Kotlin parser do;
// trimming pasted text is the caller's job.
func TestParseDoesNotTrim(t *testing.T) {
	v := loadVectors(t).Valid[0]
	for _, s := range []string{" " + v.Link, v.Link + "\n"} {
		if _, err := Parse(s); err == nil {
			t.Fatalf("parsed %q", s)
		}
	}
}
