[← Back to Candy Reader](../README_en-us.md) · [简体中文](GUIDE.md)

# Candy Reader user and developer guide

[Browser](#module-1---browser-and-ad-blocking-browser) · [Novel detection](#module-2---dual-engine-sniffer-sniff-pure-java-unit-tested) · [Reader](#module-3---reader-reader) · [Bookshelf](#module-4---bookshelf-shelf-data) · [Build and test](#build-install-test) · [Limitations](#not-included)

| | | |
|:---:|:---:|:---:|
| ![reader](../img/reader.webp) | ![reading-settings](../img/reading-settings.webp) | ![night-mode](../img/night-mode.webp) |
| ![bookshelf](../img/bookshelf.webp) | ![browser](../img/browser.webp) | ![browser-tools](../img/browser-tools.webp) |

Candy Reader is an Android browser that recognises novel pages on any site, strips the ads and clutter, and turns
them into a native reading experience with a bookshelf and whole-book caching.

- Package `com.rc.novelreader`, min SDK 23, target SDK 34, plain Java + framework views.
- The sniffer uses [jsoup](https://jsoup.org) and QR decoding uses [ZXing](https://github.com/zxing/zxing) core. WebView uses a Java ad filter by default and Brave's [adblock-rust](https://github.com/brave/adblock-rust) in the full build.
- All editions use [Java API desugaring](https://developer.android.com/studio/write/java8-support)
  with `desugar_jdk_libs_nio 2.1.5` for chapter parsing on Android 6 and 7. See **Settings → About and updates → Open source licenses**.
- UI languages: English and Simplified Chinese.
- **Settings → About and updates** keeps the installed edition and selects a compatible CPU architecture. Switch editions explicitly. Startup checks, preview releases and the backup index default to off. Downloads can run in the background, pause and resume. Installation requires approval.

## Build, install, test

Clone with `git clone --recurse-submodules https://github.com/CandyTek/CandyReader.git`. In an existing
checkout, run `git submodule update --init --recursive` after pulling to get the pinned
[RC Updater](https://github.com/CandyTek/github-rc-updater-android) source. GitHub source ZIPs omit submodules.

```
gradlew.bat :app:assembleDebug            # app/build/outputs/apk/debug/NovelSniffer-debug.apk
gradlew.bat :app:testDebugUnitTest        # sniffing-engine tests (run on the JVM, no device needed)
gradlew.bat :updater:testDebugUnitTest    # APK selection, channels, rate limits, resume and verification
adb install -r app/build/outputs/apk/debug/NovelSniffer-debug.apk
```

**Developing the updater** is possible directly in `github-rc-updater-android/updater/`. Android Studio
builds it as `:updater` so edits take effect on the next Candy Reader build. Open
`github-rc-updater-android/` separately to run the sample. Push library changes first, then commit the
updated submodule pointer in Candy Reader.

**Publishing** uses the [Candy Reader release checklist](UPDATING.md). Run `tools/build-update-apks.ps1 -Version 1.0.3 -VersionCode 4` to build Lite, ARM64 advanced ad blocking and ARM64 Full. Sign the three APKs with the same existing release key before generating the optional backup index and attaching them to one GitHub release.

**Browser ad blocking** defaults to Lite (`adblock=false` in `gradle.properties`). It includes a Java filter,
a small offline host list and element hiding. Run `gradlew.bat -Padblock=true :app:assembleDebug` or
`gradlew.bat -Padblock=true :app:assembleRelease` for the full build with the native engine, EasyList
and replacement resources. Both builds have a master switch in **Settings → Ad blocking**, site exceptions
in the tools menu and independent redirect controls.

**Tests** - JVM unit tests for the engine, on-device tests against a novel site served inside the test
(`sh tools/devtest.sh`), and a smoke run under hard conditions with leak detection (`python tools/smoke.py`).
For the smoke test, build and install the debug APK with `./gradlew :app:assembleDebug -PleakCanary=true`.
[LeakCanary](https://square.github.io/leakcanary/) is off by default.

## How it works

### Module 1 - browser and ad blocking (`browser/`)

`BrowserActivity` is a tabbed WebView browser; each `Tab` owns a lazily created WebView, so restored and
background tabs cost nothing until shown (at most six stay live, older ones reload on return).

- **Tabs** - background and incognito tabs, links that ask for a new window open as child tabs
  (closing a child returns to its parent), reopen closed tab, crash recovery of a single tab. Browser settings can also
  open tapped web links in a new foreground tab. A start page uses its current tab for links, including
  bookmarks and history. The tab button opens a
  **grid of previews**, two to a row, each with title, close button and the top of its page. A swipe along the
  address bar (or on the tab button, where a short swipe crosses many tabs) turns the page into a card in a
  **row of previews** that follows the finger, like the recent-apps view of Android; the row glides to the
  nearest card when the finger lifts and only then is that tab switched to. While swiping from the tab button,
  each preview snaps to the center and stays there through small finger movements. Hold near either edge to keep moving. The previews are drawn from what
  is on screen and kept per tab, so they cost no request.
- **Redirect controls** - the Tools menu has separate buttons for blocking cross-site taps and automatic
  redirects on the current host. Under Settings → Ad blocking, the two all-sites switches appear above
  two blocklists and two allowlists. Both switches default to off. Turn one on to use its allowlist
  instead of its blocklist. Its Tools button then edits that allowlist. All four lists remain available
  in Settings. Sites on the former shared blocklist are copied to both blocklists on upgrade.
  To open an external link once, long-press or right-click it on the original page and use the link menu.
- **Tabs after a restart** - the browser starts with one home tab by default. Turn on **Restore tabs on startup**
  to return to the last page and load the other tabs when selected. The local cache option opens cached pages
  immediately and shows a screenshot with a Refresh button if the page is missing. The screenshot option alone
  goes straight to the preview. With both options enabled, the cache takes priority. Tap Refresh in the middle
  of the screenshot or in the address bar to load the page online.
- **Home and Back** - the app can start in the bookshelf or browser. Back on the first page of a tab opens the browser home
  page. Back again closes it and returns to the most recently viewed tab. On the last home tab,
  Back stays there by default. A browser setting opens the bookshelf instead.
- **Address bar** - URL or search, suggestions from bookmarks, history and the search engine, paste-and-go,
  independent switches for bookmark and history results, bookmark star, per-page blocked counter. Tap the site icon
  to inspect the certificate, cookies and matching user scripts, or display a QR code for the current address. While you type (and on the
  start page) the icon in front opens the search engine picker. Choose an engine or open the manager to
  add, rename, edit or remove custom engines. While editing, the right-hand button submits the address or search.
  Back, the Home button or tapping below the suggestions dismisses the panel. The manager is also available in Settings.
  On every page there is a **reading-mode button**: green when a novel was recognised (tap to read), else it
  has the page looked at now. **Detect novel** in the tools menu analyzes the visible page again and
  opens the chapter or book details on success, even when the reading buttons are hidden.
- **Page controls** - match the browser controls, status bar and navigation bar to the page color.
  On Android 6 and 7, light pages keep a dark navigation bar so the white buttons remain visible.
  You can also enable faster color matching. Turn pages with the volume keys, draggable up/down buttons
  or a tap. Under **Settings → Browser controls → Tap the top or bottom to turn pages**, choose the top
  and bottom halves, thirds or quarters, or turn it off. Tap text or blank space in the upper zone to
  scroll up or in the lower zone to scroll down. Links, buttons and input fields keep their usual behavior.
  Tap-to-turn requires JavaScript.
  Choose the distance as a percentage of the visible height and optionally snap
  the buttons to the nearest side. You can also show only the page-down button.
  “Read web page aloud” (Ctrl+Shift+U) reads the article with an installed
  Android voice. You can also select text and choose “Read selection aloud”. The toolbar pauses, resumes,
  skips paragraphs and lets you jump by tapping the paragraph count. The page follows the spoken phrase,
  with word highlighting on engines that supply timing. The toolbar also shows the phrase as a caption.
  Choose a speed from 0.5× to 3×, an installed offline voice, or turn off scrolling in the voice menu.
- Under **Settings → Page content → Web page font**, choose a system family or use **More system fonts**
  to search the device by file name. You can also import a local TTF or OTF file or use one already imported
  in the reader. The browser and reader remember separate choices. Select **Use the page font** to restore
  the default. Custom fonts require JavaScript and some pages restrict which fonts can load.
- **Web page font size** under **Settings → Page content** shares its value with **Text size** in Tools.
  Enter a whole percentage from 50 to 200 or drag the slider. Tap OK to save or 100% to reset.
  Tools previews changes on the open page. Cancel restores the previous size.
- **Mark as ad page** - block one address, the host at its current port, the host on every port, or URLs
  matching a custom regular expression. Manage saved rules in ad-blocking settings.
- **Start page** - tap the landscape to type a title or URL in the address bar. Shortcuts to bookmarks,
  history, downloads and offline pages sit above home favorites, bookmark tiles and frequently visited sites.
  Long-press a link, start-page tile or address-bar result to open it in a new, incognito or background tab,
  copy its address or name, bookmark it, or add it to home favorites. On address-bar results you can also
  put the name into the address bar for editing. Long-press a home favorite to remove it.
- **QR codes** - "Scan QR code" (menu, address bar on the start page, or a long-press action) reads a code with the camera or from
  a gallery picture; a long press on a picture in a page reads the code in it. The content is shown first,
  opening or searching it is your tap.
- **Site icons** - the icon of every visited site is kept (one per host, no extra requests) and shown in
  bookmarks, history, start-page tiles, address suggestions and the tab list.
- **Library** (`LibraryActivity`) - bookmarks (edit, import/export as a standard bookmarks HTML file), history,
  downloads (system download manager: progress, open, delete) and saved offline pages, all searchable.
- **Long-press actions** - holding any of the five bottom buttons or the reload button runs an action of your
  choice (Settings > Browser controls > "Long-press actions of the buttons"): tabs, navigation, lists, page switches, and the
  novel actions (bookshelf, reading mode, detect novel, continue the book read last). Defaults: Back closes
  the tab, Forward opens the history, Home opens the bookshelf, Tabs opens a new tab.
- **Tools panel** - swipe or use the arrows to browse pages of five columns and two rows. Settings also offers
  a single scrollable five-column grid. Tap the **Customize panel** tile, tap two icons to swap positions, then
  save. Both layouts use this order. The power icon exits the app and the down chevron collapses the panel. Closing all tabs in the tab
  switcher asks for confirmation.
- The menu shows a phone or a monitor for the current tab's user agent. The address bar marks a saved offline
  archive with a disk and a local HTML document with a file icon. A file manager can open an HTML document
  in the browser by granting read access to that document.
- **Page tools** - find in page, share, long-press menus for links and images (copy a link's text or select
  part of it directly on the page with WebView’s selection handles), desktop site, night mode
  (colour inversion), image controls (show, hide on mobile data, hide), text zoom, reading view, view source, print or save as PDF, save
  offline (MHT), add to home screen, full-screen browsing, full-screen video, file upload.
- **Reading view** opens a temporary reader for the displayed document. Tap an underlined link in the
  text, or tap the center and choose **All links** to search by chapter, label or URL. The list includes
  navigation outside the article, image links, scripted controls and chapter selectors. Long-press a
  web link in the list to copy its URL. Anchors can jump within the text. Page and chapter shortcuts
  remain separate. Discovery requires JavaScript and does not activate controls or submit forms.
  Refresh keeps the reading position where possible. A failed refresh leaves the previous text
  available. Nothing is prefetched or added to the shelf.
- **Site permissions** - location, camera and microphone are asked per request; HTTP authentication, form
  resubmission and "open another app" prompts; pages can never launch other apps without a tap and a confirmation.
- **Settings** opens a category index. Each category has its own page. Browser options include the
  15 built-in search engines and any number of named custom engines, user agent, cookies, clear data (also on exit), default browser,
  and user scripts. Search by name, group or site. Sort by execution order, recent use, favorites or group.
  The list checkbox enables or disables the script. Configure automatic execution separately in the editor.
- **Run JavaScript** in the tools menu or page information shows matching scripts, last results, console output,
  timings and available error line numbers. Tap to run or hold to edit. Pin scripts, add favorites, show a script
  in the tools menu, or assign one to a long press on a browser button. The badge counts successful saved scripts.
- **Editing and trials** start with the current host and manual execution. Select an exact page, a domain with
  subdomains or all sites. Test a URL against the displayed rules. These rules take precedence until you explicitly
  reapply the header. Use `return document.title;`, promises or `await`, or evaluate an expression.
  Tap a result to expand and copy it. Drafts and recent usage are not recorded in private tabs.
- **Automatic execution** supports visible commit, DOM ready, page load, a delay and optional reruns on URL changes
  within a document. Scripts in the same phase start in execution order. Pause future runs globally or per host.
  Reload to clear page changes. Saved scripts require separate opt-in for private tabs.
- **Installation and updates** accept pasted code, `.user.js` links, URLs and UTF-8 files up to 1 MiB.
  Review source, version, author, grants and compatibility before saving. Replace a duplicate or keep both.
  Export or share individual source files. Check for updates manually or once a day when opening the manager.
  Updates require review. Dependency downloads, GM requests and automatic update checks default to off.
- **Compatibility** covers `@match`, `@include`, exclusions, `@run-at`, `@grant`, `@require` and `@resource`.
  Confirm downloads of dependencies and resources in the editor. Fetch them again after clearing the cache.
  Supported grants include `GM_addStyle`, `GM_getValue`, `GM_setValue`, `GM_deleteValue`, `GM_listValues`,
  `GM_registerMenuCommand`, `GM_getResourceText`, `GM_getResourceURL` and basic `GM_xmlhttpRequest`.
  Only run trusted scripts. Code shares the page environment. Storage is per origin and script, and document-only
  in private tabs. Browser cross-origin rules apply. Visible commit may follow site scripts. Stop cancels waiting
  and tracked timers and requests but cannot interrupt a synchronous loop.

`AdBlocker` works in three layers:

1. **Network filtering** in Lite matches domains and their subdomains, third-party ad URLs and common
   same-site ad script, frame and image paths. The full build uses Brave adblock-rust 0.13.6 with an
   offline EasyList China + EasyList snapshot. It supports initiator, resource type and HTTP method
   constraints and can return packaged replacement resources.
2. **Strict mode on novel sites** - once the sniffer has recognised a host as a novel site,
   third-party scripts and frames are blocked there too, script-initiated cross-site redirects are
   stopped, and pop-ups to other sites are dropped. A CDN/captcha allow-list keeps sites working.
   On a first visit a script redirect that fires before the sniffer has finished is held back and only
   carried out if the page turns out not to be a novel page.
3. **Element hiding** uses CSS for static and dynamically inserted elements. A script checks for floating ads
   and click-intercepting overlays. The full build also supports procedural filters and bundled scriptlets.

In **Settings → Ad blocking**, add or update subscriptions or edit **My filters**. Lite supports hosts files,
plain domains, `||domain^`, `@@||domain^` exceptions, `$third-party` and simple `##` and `#@#` element rules.
Both builds share saved lists and custom filters. Lite skips unsupported lines but keeps their original text.
Downloads require a manual update, including the suggested list in Lite. A failed update keeps the previous
rules. The full build can reset EasyList to its bundled snapshot.

The checked-in native libraries cover arm64, ARMv7, x86 and x86-64 with an Android API 23 target.
To rebuild on Windows, install Rust with the four targets listed in `tools/build-adblock.ps1` and run
`./tools/build-adblock.ps1 -Ndk <extracted-ndk-directory>`. The published builds here used Rust 1.93.1 and NDK r27d.
The Cargo lockfile pins the engine and its dependencies. The filter snapshot, resource provenance and notices
are in `app/src/adblock/assets/adblock/`.

With JavaScript and ad blocking enabled for the site, choose **Block ad element**
in the tools menu and tap a banner or frame. Adjust the highlighted area
with **Larger** or **Smaller**, then tap **Hide**. The browser saves a site-specific cosmetic rule
in **My filters**, where you can remove it to restore the element. Manual marks also work with **Hide ad elements** switched off.

Use **Mark as ad page** in the tools menu to filter links, pop-ups and embedded requests to that
address. Query parameters are part of the rule. You can remove marks in the ad blocking settings
and optionally block all page-created windows, including those triggered by a tap. Both filters
respect the ad blocking switch and site exceptions.

The feature set follows a survey of small open-source WebView browsers (Ninja, FOSS Browser and its forks,
Tuff Browser, Lightning, Yuzu). No code was taken from them: most are GPL or custom-licensed.

### Module 2 - dual-engine sniffer (`sniff/`, pure Java, unit-tested)

`Sniffer.analyze(url, html)` returns a `PageResult`: page type (chapter / book page / none), scores,
book metadata, chapter list, cleaned chapter text, next/previous/contents links.

- **Engine 1, rules (`RuleEngine`, `SiteRule`)** - CSS-selector rules, tried in the order
  user rules > learned rules > built-in template rules (`assets/rules.json`). A rule applies by host
  regex and/or by a structural *signature* selector, so one rule covers every clone of a template.
  Every field is optional.
- **Engine 2, heuristics (`HeuristicEngine`)** - three independent detectors:
  - *main text block*: text density, link density, paragraph structure, id/class hints, and the share
    of the page's text it holds (search results and portals spread text thin);
  - *navigation*: next / previous / contents links by label (text, `aria-label`, `rel`), inline script
    variables, breadcrumbs (HTML and schema.org JSON-LD), with paginated-chapter detection;
  - *chapter list*: the DOM container whose links best look like an ordered run of chapters
    (title patterns incl. Chinese numerals, URL shape, monotonic ids), de-duplicating "latest chapters"
    blocks, flipping newest-first lists, following list pagination and "all chapters" links.
  Rule selectors override the corresponding detector; the heuristics fill in everything a rule omits.
- **Learning** - when pure heuristics succeed with high confidence, the selectors they chose are stored
  as a learned rule for that host, which then also handles pages too short to score on their own.
- `ContentCleaner` removes watermarks, "remember this site" lines, nav crumbs and inline ads, and
  re-joins hard-wrapped lines of old fixed-width pages.

The browser feeds the *rendered* DOM to the sniffer; background loading uses plain HTTP first
(`net/Http`: shared user agent and cookies, GBK/GB18030 detection) and falls back to an off-screen
WebView (`net/WebFetcher`) for pages built by JavaScript or hidden behind interstitials.

### Module 3 - reader (`reader/`)

`PageView` typesets chapters itself and renders them as pages (cover / slide / instant turn) or as a
continuous vertical scroll, keeping the previous and next chapter loaded so turning never waits at a
chapter boundary. `ReaderActivity` adds the menus: contents drawer (cached chapters highlighted,
reversible, with a long press on an online chapter to clear earlier or later chapters while keeping the selected one), chapter slider,
a separate slider for pages within the open chapter (tap the page count to enter a number), font size, line spacing, themes with a night toggle, brightness, volume-key
paging, reload chapter, open the original page.
The contents drawer hides the clear and refresh actions for local books.
While a chapter loads the page shows its heading, a spinner, the step the fetch is at (contacting the site,
background browser, retry after an ad, looking for the next chapter) and the seconds waited; turning on
waits until it is there instead of skipping it. A chapter that fails says why in plain words with the
technical detail underneath, and has Retry and Open in browser on the page itself, so they turn and scroll
with it and are also there when it is the next chapter showing under the one being read. As long as you
keep reading, “Automatically retry failed chapters” retries after the configured interval.
Each web page of a split chapter has its own reader entry and cached text, even when several pages share
a title. Opening a page saves its continuation address. Optional
preloading shares the retry interval, which accepts a positive whole number of seconds and defaults to 60.
The contents drawer shows the seconds remaining beside the last chapter when it is waiting for a preload or retry.
Enter the number of chapters
in each direction. The reader requests one at a time and manual turns are immediate. A site's
error page (HTTP error status, or a "not found / try again / loading" page in the reader's template) is
never stored as a chapter.
A book without a contents page ends in a page of its own: turning past the last chapter shows the search for
the next one there, then the chapter, or "this is the last chapter" / why the search failed with the same two
buttons. The last chapter of such a book is shown as soon as its text is there, while the app is still finding
out where the book goes on. Entering reading mode on a chapter that is open in the browser uses that page's
text without asking the site for it again. "More" has a connection test that
asks Bing and Google for one page each, to tell a dead network from a dead site.
When a site puts a "prove that you are human" check in the way, the app does not keep asking: the chapter's
page says so and its button opens the site's check in a window over the book. Pass it there and the window
closes by itself, the chapter taken from the page you just saw. Caching a book stops at once on such a check
or on "too many requests". The fetchers also remember per site what they learned (pages that need the
rendering engine, sites whose last chapter simply has no next link), so the same lesson is not paid for with
a request every time.
The reader keeps the same chapter and character when the font changes, the screen rotates, the display size changes, or a
multi-window session resizes the page. Reopening the book returns to the page containing that character.
Switching themes, night mode or volume-key controls reuses the current layout, including in imported books.

The header shows the book title while the chapter heading is visible, then the chapter title.
A green stripe marks the current chapter in the contents drawer. Open **Display** to preview text size,
line spacing and themes on the page. A check mark identifies the active theme.
Tap **More** to open a bottom sheet with book tools
and direct access to appearance, controls, text and voice options.

**Settings > Reader** lets you keep the system status bar and navigation bar visible independently.
Both switches are off by default and are also available in **More**. When the status bar stays visible,
the reading background extends behind its icons. The header and book text start below them.

A new book joins the shelf after
21,000 characters by default, about seven chapters of 3,000 characters each. Forward page turns and
scrolling count across sessions for each book. Jumps and layout changes add nothing. Enter 0 to disable
automatic additions. The existing exit preference still applies to unshelved books.

- **Tap zones**: the screen is a 3x3 grid, each cell opens the menu, turns back, turns forward or does nothing.
  Default: left column back, right column forward, centre menu; one tap sets "everything but the centre
  turns forward".
- Under **Display → Font**, choose System, Serif, Monospace or Cursive. Tap **More system fonts** to search
  the device by file name. On Android 8 or later the reader also supports system TTC and OTC collections.
  The reader uses system files directly and remembers its choice independently of the browser.
  Use **Find fonts** to open a font release in the browser. Download and unzip if necessary, then use
  **Import font file** to select a TTF or OTF.
- **Themes**: five flat colours, one theme for every picture in `app/src/main/assets/paper` (ten now: five
  seamless paper textures from [ambientCG](https://ambientcg.com), CC0, and five sheets of old paper from
  papertexture.io; see the `LICENSE.txt` there), and your own: background colour, text colour, one of those
  papers or a picture. Adding a background to the app is dropping a `.jpg` or `.webp` into that folder: a
  picture that repeats seamlessly is tiled and takes the theme's colour, any other is shown as one page.
- **Keyboard**: arrows, PageUp/PageDown, Space and Enter turn pages (in scroll mode the up/down arrows move a
  few lines); `[` `]` or Ctrl+arrows change chapter; Home, M/F10 (menu), T (contents), N (night), F (search),
  B (bookmark), S (read aloud), A (auto scroll; Space pauses it), +/- (text size), Esc. The list is under Controls.
- **Settings** opens the app settings without leaving the book.
- **Layout**: left/right/top/bottom margins, line, paragraph and letter spacing, first-line indent, justified lines (on by default), bold,
  header and footer on or off.
- **Screen**: stays on always, for N minutes after the last touch (default 10), or as the system decides;
  orientation lock; warm eye-care tint.
- **Break reminder**: after N minutes of reading the reader locks for M minutes.
- **Read aloud** follows and highlights the spoken passage. Adjust speed and pitch, set a sleep timer,
  and keep listening across chapters or with the screen off. **Split by** offers sentence, comma,
  paragraph (default) and page. A page covers both columns in a spread or a screen of whole lines
  when scrolling. Longer passages are split as needed to fit the system speech limit.
- Offline voices prepare audio within the current chapter until eight seconds or six passages are ready.
  The reader skips punctuation-only passages and highlights each reply separately. Engines with streaming
  output can start playing before synthesis finishes. If Android lists a local model as online, first
  select the local model in the engine, then choose **Voice → Treat this voice as offline**. This
  applies to one engine and voice on this device. Earlier confirmations keep the two-passage limit until
  you turn the option off and confirm again. Turn it off before switching to a cloud service.
  **Reset** reconnects without resetting the sleep timer. Voices without word timing repeat the current passage.
- **Filler filter** removes clear author notes, requests for votes, donor thanks and promotions at chapter
  boundaries. Repetition alone does not remove dialogue or narration. Switch off the filter to read the
  original text. The cached copy stays intact.
- **Selection**: long-press selects the word under the finger (keep the finger down and move to take more).
  The two handles hang under the line, outside the selected text, and are held, not aimed at: the selection
  follows the handle's corner while a magnifier shows the spot (Android 9+); pull a handle past the other
  end and they swap; hold it past the last line and the page turns (scrolled text moves on) with the
  selection growing along. "Expand" grows it to the sentence, then to the paragraph. Then copy, highlight,
  note, look up, search the whole book for it, share, read aloud from there, replace or hide. Replacements (plain or regular expression, for one
  book or all) are listed and edited on their own screen, "Text replacements"; they never change the cached text.
- Bookmarks, search in the cached chapters. Going to a hit folds the search into a small bar in the page's
  top right corner (previous hit, position, next hit, end); its middle opens the list again as it was left.
- **Page curl**: a fifth page-turn mode with a folding page, its shadow and the print showing through.
- **Two pages side by side** when the screen is wide (landscape tablets); can be switched off.
- **Highlights and notes**: five colours, a note per highlight, a list per book, export as text. Tap a
  highlight to edit it.
- **Look up / translate** a selection: web search, any dictionary app that accepts text, or the AI assistant.
  Words looked up go into a **word list** with their sentence and are reviewed at growing intervals.
- **Offline English to Chinese** is available in the optional translation build. Open a web novel in reading
  mode or an imported text book and choose **More > Translate English to Chinese offline for this book**.
  The switch is off by default and saved per book. The reader translates chapter headings and English
  paragraphs on the device. Start reading while longer chapters finish and watch progress in the footer.
  Turn it off to return to the original. The cache retains the source. Translations live in memory and are
  regenerated on reopening. Paragraphs containing Han characters or unresolved character images stay intact.
  Names, idioms and long sentences may be mistranslated. Notes and bookmarks use displayed-text offsets and
  may move when switching languages.
- **Reading statistics**: minutes per day (two weeks), streak, total, time in this book, reading speed and
  the time the rest of the chapter will take. Also on the shelf menu.
- **Gestures**: swipe right from the left edge to pull out the contents. Drag back before lifting to cancel.
  Swipe left on the drawer to close it. With Android gesture navigation, start just inside the Back gesture area.
  More > Gestures lets you switch off the drawer gesture or turn on vertical brightness control
  along the left edge. Every tap zone, swipe up, swipe down and double tap can open the menu, turn a page, change
  chapter, open the contents, switch night mode, add a bookmark, start reading aloud, start auto page, search
  or leave.
- **Automatic scrolling** in every page mode (More > Auto scroll, the A key, or a tap zone / gesture). Scroll
  mode moves the text up steadily. The page modes send a line down the page that uncovers the next page behind
  it (as Legado and Moon+ Reader do), left column first when two are shown; this can be switched to a plain
  turn when the time is up. While it runs, a tap on the menu zone opens a strip with speed, pause, stop and
  menu; the volume keys change the speed, Space pauses, a finger on the page holds it. It runs on into the
  next chapter and stops at the end of the book.
- **Speed reading**: the chapter flashed piece by piece at a set pace.
- **Reading ruler**: everything but a movable band of lines is dimmed.
- **Simplified / traditional Chinese** conversion (character table from OpenCC, Apache-2.0).
- **Night theme by the clock**, shake to start or pause reading aloud.
- **Online voice**: reading aloud through a speech service of your choice instead of the system engine (an
  address with `{{speakText}}`; the simple "httpTTS" addresses made for the Legado reader work).
- **AI assistant** (off until you enter a service and key; Claude Messages API or an OpenAI-compatible
  endpoint): chapter summary, "the story so far", questions answered only from what you have read, explaining
  and translating a selection.

Tap **Import** on an empty shelf or choose **Import books → From files** in the shelf menu.
Select one or more TXT (UTF-8, UTF-16, GBK), EPUB, DOCX or PDF files.
A single imported book opens immediately. A batch stays on the shelf and reports any skipped or failed files.
The first PDF in a batch lets you choose the reading mode for the remaining PDFs.

**Scan storage for books** opens a separate screen for shared storage and mounted cards. Each row shows
the format icon, file name, size, modification time and folder. Search by name or folder, select one or
more formats, set an inclusive minimum size in KB or MB, and sort by name, size or modification date in
either direction. The limit is 200 MB per file. Select all applies only to the visible results. Selections
survive rotation and filtering, and the screen counts selected files hidden by filters. The app reads the
contents only when you import checked files. Scanning starts manually and needs all files access on
Android 11 and later. Use the folder button for the system picker without granting that permission.

**Backup and restore** saves the shelf, progress, settings, notes, statistics and word list in one zip.
You can include cached text and save to a file or a WebDAV folder.

When importing a PDF, choose its original pages or convert it into a text book for the native reader.
Text mode uses the system PDF text layer where available. On older Android versions and for pages
without embedded text, OCR builds recognize the rendered pages offline. The Chinese recognizer reads
horizontal text lines. If conversion finds no text, the original-page option is still available.

Books whose site has no contents page are read in *linked mode*: chapters are chained through their
"next chapter" links as you read or cache.

Browser settings offer pull to refresh at the top of a page, swiping inward from the left edge to go back,
and swiping inward from the right edge to go forward when there is forward history. A progress ring follows
the drag and fills when the action is ready. Release while it is filled to refresh or navigate. Settings
also offer page-colored controls that follow color changes while the page is visible. Offline pages can be
bookmarked. Browser history can group consecutive visits to a site, with a tap to inspect the pages in that group.

### Module 4 - bookshelf (`shelf/`, `data/`)

The shelf count reflects the current filters. For books without cover art, the app generates a landscape
cover locally from the title. A pin marks the top left of a pinned cover. Reading progress appears just
below the title. Opening a book reuses a single shelf image at the original resolution where possible.
Large screens and limited free memory reduce the capture size proportionally.

Long-press a book to open its action sheet. Tap a star to rate the book and tap the same star again to
clear the rating. The icons below the stars include moving the book to a folder and marking it finished.
The reading status and rating menus above the covers work together with the folder filter. The shelf
remembers these choices. The small icon beside Sort clears the active filters. Open the folder filter
and choose **Manage folders** to create, rename or delete them. Deleting a
folder returns its books to Unfiled and preserves their reading progress.

Choose **Private folder** in the folder filter or move a book there to set a password on first use.
Unlock once per session. Exiting the app locks it again. Private books stay out of **All folders**.
While locked, their reading history and bookmarks are hidden and automatic reading resume skips them.
Change the password under **Manage folders → Private folder**. Lost passwords cannot be recovered.
The password controls access in the app. Book files and backup ZIPs remain unencrypted.

When you visit a novel’s profile in a regular browser tab, the browser can correct the title, author,
cover and description of an existing shelf book when it recognises the book by its address or the
address of an existing chapter. The browser saves same-site chapter addresses found on the profile locally
so a jump to another chapter can reopen the same book. This leaves the reader’s list and position
intact and makes no extra requests. Private tabs skip this index. Clearing history removes it.

Tap the book discovery button to scan the current page again and open its details. Tap the cover or title
in that sheet to pick its replacement on the page. The browser marks books already on the shelf with a check.
Long-press the discovery button to hide it for this page visit. **Open original page** on the shelf opens
the discovered profile, or the current reading chapter when the book has no known profile.

The browser slides in from the right over the shelf and slides back out to the right when you return.
Both directions follow **Transition animation scale** in Android Developer options. Turn it off to switch instantly.

The shelf menu opens reader bookmarks, reading history and the cache queue. The shelf settings control remembering filters and the cover-opening animation. The cover opens to 100° by default. Readers can also choose a 180° turn or a dissolve. Both hinged animations move the spine in a straight line to the left edge while the cover turns. Book details show rating, finished status and a QR code for the original page (the title for a local book). Each book keeps one automatic bookmark for
each of its three most recent app sessions. Reading the same book again in one session updates that bookmark.
Manual bookmarks remain until removed. Reading history in the shelf menu lists the time and position of
each book closure. Both lists support searching book titles, chapter titles and saved excerpts.
Titles, chapter positions and descriptions each take up to two lines.
Filter history to today, the last 7 or 30 days, or an inclusive date range. Tap an entry to return to its chapter and text offset.

`ShelfActivity` is the home screen: cover grid (as many columns as the width holds, three on a phone), search box into the browser, sort orders, pinning,
optional automatic update checks at most once every 2 hours with "N new" badges, per-book cache /
clear cache / TXT export / remove. By default, three books can cache at once. Choose a limit of 1 to 10 in
**Settings > Bookshelf and startup > Books to cache at once** or from **Cache progress**.
Additional books wait in the order added and show a queued badge on the shelf. Raising the limit starts
waiting books immediately. Lowering it lets excess books finish the current chapter before waiting.
Each book has its own request interval and stop button. `DownloadService` caches each book
in reading order, following next-chapter links beyond the cached tail. Slow mode spaces requests by a user-selected interval. The cache queue shows progress and supports cancellation. PDFs imported in original-page mode retain scans and reopen at the saved page. Chapter text is stored as files,
everything else in SQLite (`data/Db`).
With Settings > Bookshelf and startup > "Continue reading on start" (off by default) starting the app opens the book read
last instead of the shelf; Back from it leads to the shelf as usual. Leaving a book that is not on the shelf asks whether to add it; "Do not ask again" keeps the answer given, and the setting next to it changes it back.

## Custom webpage recognition rules

Settings > Novel sniffing > Webpage recognition rules shows counts for generic templates, learned rules
and custom rules. Enter custom rules as a JSON array using jsoup CSS selectors with an optional `@attr` suffix.

```json
[{
  "name": "example",
  "host": "(^|\\.)example\\.com$",
  "signature": "div#chapter-body",
  "content": "div#chapter-body",
  "chapterTitle": "h1.chapter-title",
  "next": "a.next-chapter", "prev": "a.prev-chapter", "tocLink": "a.back-to-book",
  "chapterList": "ul.chapters li a",
  "bookTitle": "h1.book-name", "author": "meta[name=author]@content",
  "cover": "img.cover@src", "intro": "div.synopsis",
  "purify": ["Visit example\\.com for more"]
}]
```

## Testing aids

- `tools/mock_site/gen.py <dir>` generates a deliberately messy fake novel site (GBK template site with
  ad overlays and paginated chapters, paginated chapter list, English unnumbered list, JavaScript-rendered
  book, book without a contents page, a portal home page that must not be detected). Serve it with
  `python -m http.server 8765 --directory <dir>` and open it from the device.
- In debug builds the browser menu can mark a site as verified, failed, or non-novel. “Test lists” groups
  sites by their current mark. Tapping the active mark again clears it. Subdomains share the same mark.
- After marking a chapter verified or failed, visit the book details page on the same primary domain and
  choose Tools → Link book details. Check the cover, title, author, Start reading button and description.
  Each checkbox shows the detected value and its source on the open page. The preview makes no requests.
  Test lists lets you open either address, edit the review or unlink it. These manual checks are independent
  of page recognition, the bookshelf and fetching.
- In debuggable builds the browser's "Sniff this page" button (magnifier) saves the page DOM to
  `files/sniff/`. Pull those files into a folder and run the unit tests with `SNIFF_DIR=<folder>`:
  `RealPagesTest` writes `report.txt` there with what the engine made of each page.
  To copy one capture, list the filenames with
  `adb -s DEVICE shell run-as com.rc.novelreader ls files/sniff` and run
  `python tools/pull_sniff.py DEVICE TIMESTAMP.html`. The tool preserves the URL header and UTF-8 DOM
  under the Git-ignored `captures/sniff/`, which can be used directly as `SNIFF_DIR`.
- `VerifiedSitesTest` replays chapter captures offline through the app's `Sniffer.analyze` with
  `assets/rules.json` and a fresh engine for each input. Run
  `./gradlew.bat :app:testDebugUnitTest --tests "*VerifiedSitesTest" --offline`.
  Gradle reports chapter recognition, book title, chapter title, complete text, and navigation
  separately for each captured HTML or rendered DOM. These tests exercise the matching engine.
  WebView gestures and live JavaScript navigation run on the device.
- Git ignores `test-data/verified-sites/`. Its `sites.json` records the original marked URL and
  manual verdict (`passed` or `failed`). Both groups run the same assertions. Entries marked
  “Non-novel” on the device are excluded. Each site's `case.json` names the book and the captured pages in reading order. Each page
  has its source URL, expected chapter title, HTML input files, and a UTF-8 text file containing
  the expected prose. Review the text against the displayed page, including paragraph order and
  image-rendered characters. Text comparisons ignore whitespace and retain punctuation.
  When a chapter requires JavaScript, `requiresRendering` names the initial HTTP capture and
  `inputs` holds the rendered chapter. If the same URL also returned an error page,
  `rejectedResponse` records its HTTP status and saved HTML so the test checks that the engine rejects it.
- Record the forward control's actual destination in `nextPage` for a chapter continuation or
  `nextChapter` for a different chapter. Store JSON null for an absent destination. Use the
  destination's chapter heading or the site's contents list to distinguish the two. Consecutive
  samples must follow that link unless the later sample declares `separateSample: true`. Captures
  can also check a previous link and consecutive chapter entries from a saved contents page.
  For a page whose next address appears only after pulling at the bottom, keep `nextChapter` null
  for the initial DOM and record the observed destination in `afterScroll.nextChapter`.
  The offline device suite covers this gesture on its local server. To replay a particular live case,
  install the debug app and instrumentation APK on the test device, then run:

  ```sh
  adb -s "$DEVICE" push path/to/case.json /data/local/tmp/novel-scroll-case.json
  adb -s "$DEVICE" shell run-as com.rc.novelreader cp /data/local/tmp/novel-scroll-case.json cache/scroll-case.json
  adb -s "$DEVICE" shell am instrument -w -e class com.rc.novelreader.net.LiveScrollNavigationTest com.rc.novelreader.test/com.rc.novelreader.testing.SuiteRunner
  ```

  A checkout without the local corpus skips this suite.

### Optional offline translation

Run `./gradlew.bat -PofflineTranslate=true :app:assembleDebug` or set `offlineTranslate=true` in
`gradle.properties`. The default build skips both the model download and the native translation engine.
The translation build uses Android NDK 27.0.12077973 and CMake 3.22.1.

The first build downloads the [Firefox Translations](https://github.com/mozilla/translations) English to
Simplified Chinese release model and two vocabularies (MPL 2.0, 45,428,743 bytes total). Gradle verifies
SHA-256 hashes and caches the archives in the project's `.gradle/translation/` for later offline builds.
To use a local HTTP proxy, append `-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=10808`. Sources, license
and pinned version are in `app/src/offlineTranslate/`. Translation on the phone needs no model download,
text upload or additional site requests.

### Inline character images and optional OCR

Inline character images are stored with the book for
offline reading and are included in backups with chapter text. A chapter already cached by an
older version can be refreshed in the reader to capture previously missing images.

Choose a build with `./gradlew.bat :app:assembleRelease` and one of these options.

| Gradle option | Inline character handling |
| --- | --- |
| `-PchineseOcr=true` | Chinese PP-OCRv5 mobile recognition on ncnn. A high-confidence Han character becomes text. Uncertain predictions get a second reading at a different scale. |
| `-PofflineOcr=true` | Tesseract4Android 4.9.0 with the simplified Chinese `tessdata_fast` model. Two segmentations must agree. |
| `-PofflineOcr=false` | Display each original image at text size. |

`gradle.properties` currently selects Tesseract. The Chinese switch takes precedence. Each OCR
build bundles one engine and its model for first use offline. Both display the original image
when recognition is uncertain. For a fresh checkout, generate the Git-ignored
`app/src/chineseOcr/assets/chinese-ocr/recognizer.bin` from the model and conversion command
in `app/src/chineseOcr/assets/chinese-ocr/SOURCES.txt`. The Chinese build includes the model and prebuilt CPU library
for all four Android ABIs. To rebuild the JNI library from source, unpack the ncnn 20261020
archive identified in `app/src/chineseOcr/assets/chinese-ocr/SOURCES.txt` and pass
`-PncnnSourceDir=<folder>` with Android NDK 27.0.12077973 and CMake 3.22.1 installed.
After a JNI change, copy the four stripped Release libraries back to `app/src/chineseOcr/jniLibs/<abi>/`.

The local OCR benchmark uses Android instrumentation on an empty test device. Supply
the chosen OCR option and `-PglyphBenchmarkDir=<local-folder>` when building the debug and Android test APKs.
The folder holds the PNGs and a UTF-8 `labels.json` array with `file`, `expected`, and occurrence `count`
for each distinct image. Set an entry's `expectChineseText` or `expectTesseractText` to true
to require that engine to keep substituting its verified character. Run `com.rc.novelreader.data.GlyphOcrBenchmark` with the project's test
runner. The `GlyphBench` log reports raw recognition, accepted substitutions, errors, and elapsed time.
The Chinese build also has `com.rc.novelreader.data.ChineseGlyphTest` for cached text substitution,
unknown images and normalization of transparent or dark backgrounds.

## Hijacked navigation

Some sites answer "next chapter" with an advertiser at random: a redirect to another domain, or the ad in the
link itself. Such answers are never taken as "no more chapters". The reader asks the same address again (up to
3 times), and at the end of a book that has no chapter list it asks the last page again for its next link. In
the browser, on recognised novel sites, a tapped link that lands on another site is re-requested.

A "next chapter" button without an address (a script decides where it goes) is pressed in the background page
and the address it leads to is taken. Readers without any "next" link, which load the next chapter when you
pull up at the bottom of the page, are followed too: the background page is scrolled to its end with a simulated finger drag and the address it moves
to becomes the next chapter.

The app bundles no novel domains or book sources. Generic templates match only the structure of the page.

## Request budget

Novel sites often count requests per IP, so by default the app only requests what you ask for: the page you
browse, the chapter you turn to, a contents page you refresh. Everything else is a switch under
Settings > Chapter loading, off by default: automatic shelf update checks, the check for
new chapters at the last page, and preloading neighbouring chapters. On book pages the browser recognises
the Start reading button and saves its first chapter address. The reader discovers further chapters as
it follows the book. A manual contents refresh remains available. Covers reuse images already displayed
by the browser. Automatic retry is enabled by default while reading. Search suggestions and restoring tabs on start are off by
default too.

## Not included

App updates require compatible packages from the same project with the same application ID and signing certificate. GitHub hosts both the backup index and APKs. An outage of its download service can affect both. Silent installation and downgrades are unsupported.

Framework WebView exposes only part of the traffic available to browser extensions. WebSocket connections,
response-header/CSP modification, subresource URL rewriting, and document-start script injection are outside
this integration. Resource types are inferred from headers and file extensions when WebView omits the destination.

Switching a book between source sites, an LLM-based sniffing engine (the second engine is algorithmic), a
different voice per character, paragraph comments, MOBI import and automatic sync (the WebDAV backup is by
hand). In the browser: incognito tabs keep out of history and the tab session but
share cookies with normal tabs (a WebView limitation), `blob:` downloads, bar codes other than the square ones, page translation,
bookmark folders and sync are not implemented.
