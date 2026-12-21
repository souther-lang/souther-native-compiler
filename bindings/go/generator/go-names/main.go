// Command go-names writes what Go says of names to the table the Go generator's tests hold
// GoNames to:
//
//	cd bindings/go/generator/go-names && go run .
//
// Its first line says which Go wrote it, after "#". Each other line is a kind, a space and what
// Go says: "keyword" and a word go/token takes for a keyword, "universe" and a name go/types
// declares in the universe block, or "path", 1 or 0 and an import path, 1 where x/mod's
// module.CheckPath takes it for a module's path. Every path is printable ASCII and holds no space.
package main

import (
	"fmt"
	"go/token"
	"go/types"
	"os"
	"path/filepath"
	"runtime"
	"sort"
	"strings"

	"golang.org/x/mod/module"
)

const table = "../src/test/resources/souther/bindings/go/go-names.txt"

func main() {
	var lines []string
	for t := token.Token(0); t < token.Token(256); t++ {
		if token.IsKeyword(t.String()) && t.IsKeyword() {
			lines = append(lines, "keyword "+t.String())
		}
	}
	names := types.Universe.Names()
	sort.Strings(names)
	for _, name := range names {
		lines = append(lines, "universe "+name)
	}
	for _, path := range paths() {
		answer := "0"
		if module.CheckPath(path) == nil {
			answer = "1"
		}
		lines = append(lines, "path "+answer+" "+path)
	}
	text := "# " + runtime.Version() + " go/token go/types golang.org/x/mod/module\n" +
		strings.Join(lines, "\n") + "\n"
	if err := os.MkdirAll(filepath.Dir(table), 0o755); err != nil {
		panic(err)
	}
	if err := os.WriteFile(table, []byte(text), 0o644); err != nil {
		panic(err)
	}
	fmt.Println(len(lines), "lines written to", table)
}

// paths are the import paths asked: each part a binding's path could have, first and after a
// first part, every printable ASCII character in a part, and every ending a major version can
// have.
func paths() []string {
	firsts := []string{"example.com", "Example.com", "example", "-example.com", "example-.com",
		"ex_ample.com", "ex~ample.com", "example.com.", ".example.com", "1.2", "a.b", "con.com",
		"gopkg.in", "x~1.com", "eé.com"}
	parts := []string{"acme", "Acme", "a-b", "a_b", "a~b", "a.b", "-acme", "acme-", ".acme",
		"acme.", "...", "acme~1", "acme~", "con", "CON.x", "nul.txt", "com1", "com10", "lpt9",
		"internal", "a b", "é"}
	endings := []string{"", "/v0", "/v1", "/v2", "/v01", "/v10", "/v2.0", "/v2a", "/V2", "/v",
		".v1", ".v0", ".v2-unstable", "/v2/", "//v2"}
	var asked []string
	for _, first := range firsts {
		asked = append(asked, first, first+"/")
		for _, part := range parts {
			for _, ending := range endings {
				asked = append(asked, first+"/"+part+ending)
			}
		}
	}
	for c := byte(0x21); c < 0x7f; c++ {
		asked = append(asked, "example.com/a"+string(c)+"b", "exam"+string(c)+"ple.com/a")
	}
	asked = append(asked, "", "/example.com", "example.com//a")
	var printable []string
	seen := map[string]bool{}
	for _, path := range asked {
		if !seen[path] && path != "" && !strings.ContainsAny(path, " é") {
			seen[path] = true
			printable = append(printable, path)
		}
	}
	return printable
}
