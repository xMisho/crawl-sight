# Local hreflang demo

The English, Turkish, and German pages link to one another in their navigation.
The Turkish page is deliberately missing the hreflang declaration back to
the English page.

You’ll need Python 3, Maven, and Java 21 or newer. Run the commands from the
repository root.

## 1. Start the site in Terminal 1

Use a temporary copy so you can fix the demo without editing the tracked fixture.
Leave the server running.

```sh
demo_site=$(mktemp -d)
cp demo/hreflang/* "$demo_site/"
printf 'Demo files: %s\n' "$demo_site"
python3 -m http.server 8000 --bind 127.0.0.1 --directory "$demo_site"
```

## 2. Run the crawl in Terminal 2

```sh
mvn -f backend/pom.xml clean package
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar crawl http://127.0.0.1:8000/en.html 10
```

The report should show three successful page requests and one finding.

```text
Hreflang reciprocity findings: 1
  missing return link [tr] http://127.0.0.1:8000/en.html -> http://127.0.0.1:8000/tr.html
```

The arrow shows the existing English-to-Turkish declaration. The missing
declaration goes in the opposite direction.

## 3. Add the return link and rerun

Open `tr.html` from the temporary directory printed in Terminal 1. Add this
line inside its `<head>` and save the file.

```html
<link rel="alternate" hreflang="en" href="/en.html">
```

Rerun the Java command in Terminal 2. The report should now show
`Hreflang reciprocity findings: 0`. Press **Ctrl+C** in Terminal 1 when you’re done.

## Export the before-and-after reports

Add `--csv before.csv` to the crawl command in step 2, then use
`--csv after.csv` when you rerun it in step 3. The first file should contain one
finding beneath the header. The second should contain only the header. Use new
filenames if you’ve already created those reports.


## Compare the two crawls

Add `--json before.json` to the crawl in step 2. After you add the return link,
save a full recrawl with `--json after.json`. Then recrawl the fixed site with
a page limit of `1` and save it as `limited.json`. Use distinct, unused filenames.

```sh
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar compare before.json after.json
java -jar backend/target/crawl-sight-0.1.0-SNAPSHOT.jar compare before.json limited.json
```

The full comparison reports the missing return link as **Resolved**. The
limited comparison reports it as **Unverified** because the Turkish page was
outside the page limit. The German variant is also unverified in that run.
