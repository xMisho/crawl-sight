# Dashboard design system

Use [tokens.css](../dashboard/src/tokens.css) for theme values and [index.css](../dashboard/src/index.css) for shared presentation. The existing theme preference selects the light palette through `data-theme="light"` on the root element. Dark is the default.

## Choosing a token

| Purpose | Variable |
| --- | --- |
| Workspace, cards, inset sections | `--background`, `--surface`, `--raised` |
| Separators and input outlines | `--border`, `--control-border` |
| Body and supporting text | `--text`, `--muted` |
| Links and keyboard focus | `--accent` |
| Primary action and its text | `--primary`, `--on-primary` |
| Remediation priorities | `--priority-p1` through `--priority-p4` |
| Finding severity | `--severity-high`, `--severity-medium`, `--severity-low`, `--severity-info` |

Use the matching job, outcome or severity token for a status. Keep its text label visible. A priority describes the order of remediation and a severity describes the finding itself. Charts use the corresponding series key so that changing series order preserves meaning.

## Building a screen

Reuse [the UI components](../dashboard/src/components/ui/index.tsx). Use a labelled native select with the input class for dropdowns. Use the button's pressed state for mutually exclusive view controls. Provide accessible names for icon buttons even when they have a tooltip.

Space elements in 4 px increments with the space tokens. Body text is 14 px at default zoom, table text 13 px and supporting text 12 px. Inter Latin and Latin Extended are packaged locally. Other scripts use system fallback fonts. Keep technical identifiers in the data font and align numbers with tabular figures.

## Reviewing changes

Run the packaged browser tests after building the JAR. The design tests exercise both themes, keyboard dismissal, font loading, accessible names, contrast and horizontal overflow. Check compact widths with real data and long URLs. Tables may scroll inside their labelled region. Keep print styles independent of the active screen theme.

## Application layout and navigation

Define destinations in [navigation.ts](../dashboard/src/components/layout/navigation.ts) and set a title, optional parent and description on the route handle in [App.tsx](../dashboard/src/App.tsx). The header and page title use that handle. The desktop sidebar and mobile drawer share the same navigation groups. The desktop preference uses `crawlsight.sidebar.collapsed` and stays independent of the drawer.

Use a top-level `page-actions` container for contextual controls. It aligns beside the page heading on desktop and stacks below it on small screens. Keep wide tables in the shared Table component so scrolling stays within the table.

Back and Forward restore the active report section within the current document. Reloading a report or opening its URL starts on Findings with any deep-linked filters and finding selection preserved. The URL opened from the Action Plan travels in browser history state and is omitted from the shared link.

Temporary mode keeps the Websites and Audit history links available to explain the storage requirement. Schedules, Monitoring and Notifications appear as unavailable controls. Compare still accepts uploaded reports.
