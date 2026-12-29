# Licenses and notices

CrawlSight's own code is distributed under the [MIT license](../LICENSE).
The executable JAR includes a copy at `META-INF/LICENSE`.

## Dashboard

The production build collects dependency notices in
`BOOT-INF/classes/dashboard/licenses/dashboard.md`. The React Router entry also covers the identical license shipped with
`react-router-dom`. The export worker uses
additional libraries. Their license texts are packaged in the same directory.

- [pdfmake](../dashboard/public/licenses/pdfmake.txt) generates PDFs.
- [fflate](../dashboard/public/licenses/fflate.txt) compresses Excel workbooks.
- [bidi-js](../dashboard/public/licenses/bidi-js.txt) handles bidirectional text.
  Its dependency [require-from-string](../dashboard/public/licenses/require-from-string.txt)
  is also covered by the MIT license.

The dashboard uses [Inter](../dashboard/public/licenses/Inter.txt). PDF exports
use [Roboto](../dashboard/public/licenses/Roboto.txt) and
[IBM Plex Sans Arabic](../dashboard/public/licenses/IBMPlexSansArabic.txt).
These fonts are distributed under the SIL Open Font License 1.1.

## Java libraries

The [Maven build](../backend/pom.xml) packages Java dependencies as individual
JARs under `BOOT-INF/lib/`. Each library retains its own license and notice
files where supplied. Run `mvn -f backend/pom.xml dependency:tree -Dscope=runtime`
from a source checkout to inspect the dependency graph.

When updating dependencies, review the generated dashboard notices and refresh
the separate export and font notices from the versions being distributed.
