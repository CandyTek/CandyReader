# AGENTS.md

Working notes for coding agents on **Candy Reader** (糖果阅读), an Android browser that recognises novel
pages on arbitrary sites, strips ads, and reads them in a native reader with a bookshelf and whole-book caching.
`README.md` describes the product and architecture for humans; this file is about how to change it safely.

## 1. Ground rules

- **Plain Java, framework views only.** No Kotlin, no AndroidX, no Compose, no view binding. Activities extend
  `android.app.Activity`; settings use the deprecated `PreferenceFragment` on purpose. Layouts are XML only for
  the big screens; dialogs, sheets and list rows are built in code.
- **Base runtime dependencies: jsoup, and ZXing core for QR codes** (`com.google.zxing:core:3.3.3`, Apache 2.0,
  added at the owner's request on 2026-11-24; 3.3.x is the last line that runs on minSdk 23 without
  desugaring, so do not bump it). The owner approved `com.android.tools:desugar_jdk_libs_nio:2.1.5`
  for Java API compatibility on Android 6 and 7. Keep core library desugaring enabled in all app
  builds. Browser ad filtering defaults to Java Lite. The full build uses Brave
  adblock-rust through JNI, an offline EasyList snapshot and bundled resources. The owner approved Tesseract4Android and its bundled simplified Chinese
  model for `-PofflineOcr=true` and a second Chinese recognizer for `-PchineseOcr=true`
  (PP-OCRv5 mobile on ncnn, with a small C++ JNI bridge). Each build retains original character images
  in the book cache. See README for build switches. Do not add other libraries without asking. `org.json` and JUnit are test-only
  (Android provides `org.json` at runtime). **LeakCanary 2.14 is `debugImplementation` only** (owner's
  request, 2026-11-25): it brings Kotlin and AndroidX into the debug package, and none of that may reach a
  release or be called from the app's code.
- **The owner wants the browser as feature-rich as possible.** When in doubt include the feature and say what
  was left out, rather than trimming.
- **No hard-coded websites (owner's rule).** Never add a host name, a per-site selector or a per-site branch
  to code or to `assets/rules.json` to make one site work. When a site fails, find the general property it
  violates (URL form, markup habit, navigation trick) and teach the heuristics that property, so every site
  built the same way works too. Built-in rules may only match by structural `signature` (a template shared by
  many clones), never by `host`. Host-keyed rules exist only as data: rules learned at run time and rules the
  user writes. Every such fix gets a `SnifferTest` case on invented markup with a made-up domain, not a copy of
  the real page.
- **Request budget (owner's rule).** Novel sites count requests per IP. The app may only make the requests
  the user directly asked for: the page in the browser, the chapter being turned to, a contents page the user
  refreshes or a book needs to open at all, and caching the user started. Anything else that touches the
  network (update checks, preloading, covers, suggestions, background refreshes, any future "nice to have")
  must sit behind a switch that **defaults to off**, in both `prefs.xml` and the `getBoolean(key, false)` call,
  with a manual alternative where it makes sense. See "Optional requests" in section 6.
- **Licence:** the repository carries a GPL-3.0 `LICENSE`. Third-party ad-filtering notices are in
  `app/src/adblock/assets/adblock/`. The app's GPL text stays in `app/src/main/assets/licenses/` in every build. Before copying code
  from another project, check that its licence is GPL-3.0-compatible and ask the owner.
- **Git:** branch `main`, remote `origin` on GitHub (releases there feed the app's update check). Commit or
  push only when asked.
- **Two UI languages.** Every user-visible string goes into both `res/values/strings.xml` and
  `res/values-zh/strings.xml`. No hard-coded UI text in Java.
- Package `com.rc.novelreader`, minSdk 23, targetSdk 34, compileSdk 35. Guard newer APIs with
  `Build.VERSION.SDK_INT` (see `hideSystemBars`, `addToHomeScreen`, `Downloads.saveBytes`).

## 2. Traps on this machine (each has already cost time)

1. **Git Bash heredocs eat backslashes** (`\\` becomes `\`, even with `<<'EOF'`). Never write Java, JSON or
   regex text through a heredoc, and never drive a Python patch that contains `\\n` or regex escapes from one:
   the search string silently stops matching or the output is corrupted. Use the Edit/Write tools, or save the
   script to a file first. Heredocs are fine for text without backslashes.
2. **Full-width punctuation typed into source arrives as ASCII** (`（ ） ， ： ！ ？` and full-width digits).
   In Java write `\uFFxx` escapes, in XML `&#xFFxx;`. Ideographs and `。 、 【】 《》` survive. A regex class
   that was meant to contain full-width characters compiles fine and matches nothing, so test with escapes too.
3. **PowerShell `>` corrupts binary adb output.** Use `adb pull`, not `adb exec-out ... > file`.
4. **adb paths under Git Bash** get rewritten (`/sdcard/x` becomes `C:/Program Files/Git/sdcard/x`). Prefix
   with `MSYS_NO_PATHCONV=1`.
5. **Low memory.** Gradle is capped at `-Xmx1024m` in `gradle.properties`; leave it.
6. **Windows lets two servers listen on one port**; requests then reach either. A mock server left running
   from an earlier session makes pages come and go at random. `tools/smoke.py` refuses to start when its
   ports answer; check `netstat -ano | grep LISTENING` when a mock page behaves oddly. Python also takes
   seconds to start here: wait for the port before opening a page.
7. A method named `setImmersive(boolean)` clashes with `Activity.setImmersive`; similar framework names are
   easy to hit in `Activity` subclasses.
8. Test chapter recognition on API 23 or 24 after changing D8/R8, jsoup or text cleaning. jsoup
   calls `ThreadLocal.withInitial`, which needs core library desugaring there. Android 7's regex
   engine accepts `sc=Latin` and `sc=Cyrillic` but rejects `IsLatin` and `IsCyrillic`.
   Run `ChapterCompatibilityTest` and `ArticleReaderTest` together on the device.

## 3. Build, test, install

Clone with `--recurse-submodules`. If `github-rc-updater-android/updater/build.gradle` is absent,
run `git submodule update --init --recursive` in the root before building. Keep local edits in the
submodule intact. See `docs/UPDATING.md` for the two-repository workflow.

Environment already set in the shell: `JAVA_HOME` = Android Studio JBR (JDK 21), `GRADLE_USER_HOME` =
`I:\android\.gradle`, SDK at `I:\AndroidSdk` (`local.properties`). Gradle 8.9 wrapper (Tencent mirror),
AGP 8.7.3, Maven through Aliyun mirrors.

```sh
./gradlew.bat :app:assembleDebug --console=plain -q        # app/build/outputs/apk/debug/NovelSniffer-debug.apk
./gradlew.bat :app:testDebugUnitTest :updater:testDebugUnitTest --console=plain -q    # JVM tests, no device
adb -s 192.168.0.123:5555 install -r app/build/outputs/apk/debug/NovelSniffer-debug.apk
```

The noise to filter from build output is the `source value 8` / deprecation warnings; anything else is real.
Test results: `app/build/test-results/testDebugUnitTest/*.xml`. The portable tests run alongside
`VerifiedSitesTest`, whose case count depends on the local, Git-ignored captures.

Two more layers run on a device (section 4): `sh tools/devtest.sh` (instrumentation tests inside the app) and
`python tools/smoke.py` (the app driven from the PC under hard conditions, with the leak report).

## 4. Test device

- The owner's own phone is `192.168.0.208:5555` (Android 15, 1080x2400). It holds real reading data: never
  `pm clear` it, install only with `install -r`, do not unlock it if the screen is locked, and do not repeat
  notification text seen there. App data can be read without the UI:
  `adb exec-out run-as com.rc.novelreader cat databases/novel.db > novel.db` (also `shared_prefs/...xml`).
  `UIDRIVE_DEVICE=192.168.0.208:5555` points `tools/uidrive.py` at it.
- `192.168.0.123:5555` over TCP (`adb connect` first if it shows as not found). Always pass `-s`; other
  devices are often attached.
- AOSP arm64, Android 13, WebView 109, system locale Chinese, usually **landscape 1920x1080 at 160 dpi** (it was portrait 1080x1920 on 2026-11-12; run `wm size`): check wide
  layouts (sheets are capped at 520dp, the start page column at 560dp).
- Its home app is another app of the owner's (`com.jiuxin.scalp_detection`). When our browser finishes (Back
  with no history and no shelf underneath) that app appears. This is not a crash; confirm with
  `adb logcat -d -s AndroidRuntime:E`.
- The dev PC is `192.168.0.200` on the same LAN.
- Network is mainland China. Reachable: Bing, Baidu, `anti-ad.net`, GitHub API and codeload (github.com HTML
  is slow). Not reachable: Google, Wikisource, RoyalRoad. Real novel sites that work with a public-domain book:
  `https://www.zggdwx.com/xiyou.html`, `http://www.purepen.com/xyj/index.htm` (GB2312),
  `xiyouji.5000yan.com` (slow, sometimes times out).
- Leave the device clean when done: `pm clear com.rc.novelreader`, remove files you pushed, stop servers.

### On-device tests (`app/src/androidTest`, `tools/devtest.sh`)

```sh
sh tools/devtest.sh                                         # full suite, about twelve minutes on the test device
sh tools/devtest.sh com.rc.novelreader.data.LibraryTest     # some classes, comma separated
KEEP_TEST_VOICE=1 sh tools/devtest.sh                      # keep only a confirmed local voice on this device
```

- **Never run `gradlew connectedAndroidTest`**: it installs and runs on every attached device, the owner's
  phone included, and the tests write into the app's data. The script builds, installs on one device
  (`DEVICE=`, refuses the owner's phone), clears the app before and after. The runner itself refuses to start
  when the app already holds a book or a history entry.
- No AndroidX here either: `testing/SuiteRunner` is a plain `Instrumentation` that runs JUnit 4 through
  `JUnitCore` (a new test class must be added to its `ALL` list); `testing/Ui` starts activities and waits on
  the main thread. Test classes sit in the package of what they test and use package-private members
  (`ReaderActivity.page`, `BrowserActivity.tabs`, `ChapterLayout`).
- `testing/MiniSite` is an invented novel site served on 127.0.0.1 inside the test process (book with
  contents, book chained by next links, GBK, 3000 chapters, a 4000-paragraph chapter, a 200 000-character
  paragraph, 4000 nested elements, redirect loop, 8 MB body, cut body, slow, empty, random bytes, a human
  check, a portal). It counts requests: several tests assert the request budget (one request per chapter,
  nothing fetched ahead, background tabs silent, imported books silent).
- What they cover: `Http`, `PageFetcher`, `Db`, `Library` (book from contents, growing contents, failed
  chapter leaves nothing, eight readers of one chapter share one request, linked book, 3000 chapters),
  `LocalBooks`, `Backup` (secrets never written, restore, hostile zip), `ChapterLayout` on extreme text and
  page shapes, the reader on screen (five page modes, rotation, extreme settings, failed chapter and retry,
  end of book, saved place, a huge paragraph), the browser on screen (sniffing, 14 + 20 tabs with at most six
  WebViews, incognito, pages that are not pages), every other activity empty and full (120 books, 1500
  history rows) and opened with nonsense extras.
- `ArticleReaderTest` covers simultaneous page and chapter controls, underlined text taps, page anchors,
  image-only menus, a searchable 3000-link directory, delegated and replaced controls, click blocking,
  in-place navigation, refresh and failure recovery, display preferences and saving inline character images.
  `ShelfImportTest` covers the four entry points, the scanner's file-picker fallback, rotation,
  cancellation, repeated links and renames. Verify system storage permissions manually.

### Smoke test under hard conditions (`tools/smoke.py`)

```sh
python tools/smoke.py                 # all scenarios, about 25 minutes; --list names them
python tools/smoke.py marathon churn  # some of them
```

Build with `./gradlew.bat :app:assembleDebug -PleakCanary=true` and install that debug APK on the
test device first. LeakCanary is off in ordinary builds. The script generates the mock site, starts the three servers (plain 8765,
`chaos_server.py` 8766, hijack 8767), clears the app, and for each scenario checks logcat for a crash or ANR of
the app and that the expected screen is in front. Scenarios: plain read, rotation storm, font scale and
display density extremes, "don't keep activities", death in front, kill in the background with tabs, 40
tabs, 400 page turns, the chaos site (503, cut connections, stalls), the site going away mid-book, the
hijack / flaky / human-check books, open-close churn, three exits during system speech (`reader_speech`,
needs a working system voice), and two monkey runs of 6000 events. The script preserves LeakCanary logs
across scenarios and checks them after backgrounding the app. Missing or disabled detection fails the check.
See `leakcanary.txt` in the log folder it prints. It changes rotation, font scale, density, "don't keep activities" and the
status bar on the device and restores them in a `finally`; if it is killed hard, run
`adb shell wm density reset; adb shell settings put system font_scale 1.0; adb shell settings put global
always_finish_activities 0; adb shell cmd statusbar disable-for-setup false`. Wi-Fi is never switched off:
it carries adb. Network trouble is simulated on the server side instead.

### Mock novel site

```sh
python tools/mock_site/gen.py <dir>          # N88=<n> sets the chapter count of book 88 (default 60)
python -m http.server 8765 --bind 0.0.0.0 --directory <dir>     # serve <dir> itself: links are root-relative
```

`python tools/mock_site/hijack_server.py` (port 8767, start at `/h/c1.html`) is a book without a contents page
whose site sells its navigation: the first request for chapters 2 and 5 is answered with a redirect to another
domain, and the first rendering of chapters 3 and 6 has that domain in the "next" link. It logs every hit, so
the retries (and the absence of preloading) can be read from its output. The same server has `/e/c1.html`..`c8`,
a book on a site that fails now and then: chapter 3 answers its first two requests with 404 and an error page
in the reader template, chapter 5 answers its first two with that page and status 200 (the first failing load
on a host is two requests, plain and rendered; once rendering has not helped there, a failure is one). And
`/v/c1.html`..`c8`, a book behind a human check: from chapter 3 on, a visitor without the cookie `human=1` gets
status 403 and a page with one button that sets the cookie and reloads.

Open `http://192.168.0.200:8765/` on the device. Contents:

| Path | What it exercises |
|---|---|
| `/` | portal home page that must **not** be detected |
| `/book/88/`, `/book/88/1001.html`... | GBK definition-list template, ad banner, click-hijack overlay, scripted redirect to `casino-ads-example.com` after 2.5 s, chapters 5 and 6 split over pages |
| `/m/7/` | chapter list paginated over 3 pages |
| `/novel/glass-harbor/` | English, unnumbered titles, newest first |
| `/js/3/` | book and chapters rendered by JavaScript (needs the WebView fetcher) |
| `/solo/c1.html` .. `c8` | no contents page: linked mode |

### Driving the UI

`tools/uidrive.py` runs steps against the device and finds views by text, content description or resource id:

```sh
python tools/uidrive.py url:http://192.168.0.200:8765/book/88/ wait:2 dump:fab tap:btnMenu tap:页内查找 shot:out
```

Steps: `url:` (opens in the browser), `tap:`, `long:`, `xy:x,y`, `longxy:x,y`, `text:` (ASCII only),
`key:<code>` (4 = Back, 3 = Home, 66 = Enter), `wait:<s>`, `dump[:filter]`, `shot:<name>`.
Things that have gone wrong while driving:

- `uiautomator` reports WebView links that are scrolled off-screen with coordinates lying over our bottom bar;
  tapping them presses **our** Back/Home buttons. Keep test targets in the first screenful.
- One Back too many closes the browser; `dump` before acting when unsure which screen is up.
- The reader draws its own text (`PageView`), so it has no text nodes; Back in the reader raises an
  "add to bookshelf?" dialog for books not on the shelf.
- UI labels are Chinese on this device; resource ids (`btnMenu`, `fab`, `url`, `tabCount`, `siteIcon`,
  `btnStar`, `exitFull`, `findCount`) are stable.
- Geolocation, camera and microphone prompts never appear on plain HTTP (Chromium requires HTTPS).

### Site test record (debug builds)

Behind `BuildConfig.DEBUG`, the browser menu offers "Mark verified", "Mark failed", "Mark as non-novel site"
and "Test lists". Tapping the active mark again removes it. `SiteTests` stores one verdict per primary domain
(`Urls.registrable`, so `m.` and `www.` share one entry). `BrowserActivity.refreshTestBadge` shows a green
verified badge, a red failed badge or a blue-grey non-novel badge. It is a notebook for the owner's manual
testing only: it must never influence sniffing, fetching or ad blocking (that would be a hard-coded site list).
“Link book details” pairs a verified or failed chapter with another page on the same primary domain.
`SiteProfileDialog` previews each field from the displayed DOM through `Sniffer.previewProfile`.
Keep previews read-only, including on partially recognised pages. Never fetch the profile or its cover.
The original verdict string stays intact. A companion `profile:<domain>` string set holds the URL and the
names of the correct fields. Changing chapters, clearing the verdict or marking non-novel removes the set.

### Replaying real pages through the engine

In debuggable builds, "Detect novel" (识别小说) in the browser menu saves the rendered DOM to
`files/sniff/<time>.html` (first line `<!--URL:...-->`). Pull them and run
`SNIFF_DIR=<folder> ./gradlew.bat :app:testDebugUnitTest`; `RealPagesTest` writes `report.txt` there. Use this
to reproduce a misdetection in a unit test before changing heuristics.

## 5. Code map

```
App.java                 Application: UA (WebView UA minus "; wv"), MAIN handler, IO executor, SNIFFER singleton,
                         prefs(), toast(), dp()
util/Urls.java           resolve, normalize, host, registrable, sameSite, chapterKey, pageNo, sameChapter, fromInput
util/Texts.java          chapter-title patterns (STRONG/WEAK), Chinese numerals, wlen (CJK = 2)
util/BookParser.java     pure Java: text file -> chapters, EPUB (zip + jsoup) -> chapters
util/Hanzi.java          pure Java: simplified/traditional conversion from assets/hanzi.txt
:updater                 Android library in github-rc-updater-android/updater/ (Git submodule).
                         GitHub releases, APK selection, UI, download and install.
                         Versions.newer also compares userscript header versions.
util/QrDecoder.java      pure Java around ZXing: a camera frame or a picture -> the text of the square code in it

sniff/                   PURE JAVA, no android.* imports: runs in JVM tests
  Sniffer.java           analyze(url, html) -> PageResult; learns per-host rules from confident heuristics
  RuleEngine.java        picks a SiteRule: user > learned > built-in, by host regex and/or signature selector
  SiteRule.java          rule model + JSON; selector syntax "css@attr"
  HeuristicEngine.java   main-text block, nav links, chapter list, scores (the largest and most delicate file)
  ContentCleaner.java    ad/watermark line removal, hard-wrap reflow
  FillerFilter.java      author notes / promotion at the two ends of a chapter (applied by the reader, not stored)
  ErrorPage.java         a site's "not found / failed / try again / loading" page that passes for a short chapter
  Challenge.java         a "prove that you are human" page (the widget's markup, or what a short page says)
  PageResult.java        Type NONE/DETAIL/CHAPTER, BookInfo, ChapterRef, scores, selectors chosen
  Dom.java               jsoup helpers

net/Http.java            HttpURLConnection: manual redirects, CookieManager cookies, charset sniffing -> GB18030,
                         6 MB cap. get() for HTML, getBytes() for binaries
net/WebFetcher.java      off-screen WebView fetch for JS-rendered pages; decodeJs() unquotes evaluateJavascript results
net/PageFetcher.java     HTTP first, WebView fallback; watch() reports the stages of a fetch to the calling thread
net/FetchError.java      an answer that is not the page: HTTP status, other site, error page, no text

browser/
  BrowserActivity.java   tabs list, chrome (bars, start page, suggestions, find bar), menu and tab sheets,
                         long-press menu, permissions, fullscreen, clear data, reading-mode entry
  Tab.java               one tab: lazy WebView, WebViewClient/ChromeClient, per-page state, sniff scheduling
  AdBlocker.java         WebView request/navigation decisions and cosmetic injection
  AdFilterLists.java     offline EasyList, atomic subscription changes, migration and manual rules
  FilterEngine.java      selected at build time from adblockLite/java (Java) or adblock/java (JNI)
  Downloads.java         DownloadManager enqueue, data: URLs, file names
  LibraryActivity.java   bookmarks / history / downloads / offline pages, bookmark import-export
  BarActions.java        what a long press on each bar button does: action ids, names, the settings dialog
  UserScripts.java       saved scripts, userscript headers and include/exclude matching. Tab runs each matching
                         automatic script separately after load. PageInfoSheet also runs scripts on demand.
  SiteTests.java         debug builds only: the owner's hand-test verdict per primary domain (prefs file "site_tests")
  Favicons.java          one site icon per host (files/favicons/v2@<host>.png + memory cache), fed by
                         WebView's history and live icon; used by bookmarks, search engines, history, tiles and tabs
  TabThumbs.java         a half-size picture per tab (Tab.thumb, files/tabthumbs/<tab id>.jpg), drawn from the
                         view on screen
  TabSwitcher.java       the two tab views made of those pictures: the grid and the swipe carousel
  ToolsPanel.java        five-column tools menu, ToolsPager, position editor and fixed footer. The saved
                         order uses resource names; state-dependent labels share one stable order key.
  SearchEngines.java     the engines of the pref "search_engine", their icon, the drop-down that switches
  SearchEnginesActivity.java  named custom engines and default selection, opened from the picker or Settings
  ScanActivity.java      QR codes from the camera (framework Camera + TextureView) or a gallery picture

reader/                  PageView (own typesetting: StaticLayout per paragraph, 3 chapter slots, modes
                         COVER/SLIDE/NONE/SCROLL, tap grid, text selection, highlight), ChapterLayout,
                         ReaderActivity (menus, TOC drawer, overlays), ReaderSheets (every dialog behind "More"),
                         ReaderPrefs (all settings + themes), Backgrounds (papers found in assets/paper, pictures),
                         TextRules (user replacements), Speaker + SpeakService (text-to-speech, system
                         engine or a web service), ReaderTools (dialogs: notes, statistics, word list, look-up,
                         AI, gestures, speed reading), Notes, Stats, Vocab, Ai (the optional assistant's HTTP)
shelf/                   ShelfActivity (launcher), BookSheet, Covers/CoverView, DownloadService (book caching)
data/                    Db (SQLite), Library (book logic), RuleStore (rules + novel hosts), Events, Book, Chapter,
                         LocalBooks (TXT/EPUB/DOCX/PDF import), PdfText (system PDF text extraction, per-page
                         offline OCR fallback), Backup (zip of everything, restore, WebDAV put/get)
settings/                SettingsActivity (+ res/xml/prefs.xml), RulesActivity, ScriptsActivity

main/assets/rules.json   built-in template rules
main/assets/             shared adhosts.txt, cosmetic.js, element picker and adblock/ CSS rules and script
adblock/assets/          full build's EasyList, native engine resources and third-party notices
```

## 6. How the pieces behave (read before editing)

### Sniffing

- A page is a chapter when `chapterScore >= 60`, a book page when `detailScore >= 50`. Rule selectors override
  the matching detector; heuristics fill in whatever a rule omits.
- Learning: a heuristic chapter result with score >= 85, or a book result with score >= 65 and >= 10 chapters,
  is stored as a learned rule for the host.
- `r.confidence() >= 70` in the browser marks the host as a **novel host** (`RuleStore.addNovelHost`), which
  switches ad blocking to strict mode there.
- **A page in the browser is looked at twice (owner's request, 2026-11-24):** two seconds after its markup
  has been read (`Tab.watchDom` polls `document.readyState` from `onPageCommitVisible`, then `domScan`), and
  250 ms after the load event (`onPageFinished`), which keeps its two later retries for script-rendered
  text. The first look does not wait for pictures and ad scripts that never finish; it is skipped when a
  novel was already found. Both only read the DOM. The reading-mode button in the address bar (`btnRead`) is
  there on every http page: green when `sniffed` is set, otherwise a tap is `Tab.sniffThenRead` (a manual
  look that opens the reader when it finds a novel). The browser switch `hide_sniff_buttons` hides both the
  address-bar and floating buttons. Detection and the tools menu still work.
- The browser feeds the **rendered** DOM (`outerHTML` through `evaluateJavascript`); background loading feeds
  HTTP-fetched HTML. Both must keep working, so do not rely on script-generated markup in the engine.
- Site habits the heuristics already cover (keep them working, each has a test): chapter addresses that end
  in a slash (`/book/20261/` is a page, `Urls.dirOf` and `guessTocUrl` treat it so); chapter lists collapsed
  behind a "show all" button, i.e. runs of 8+ hidden links (`Dom.clean` keeps those, other hidden nodes go);
  lists whose links wrap block elements (`<a><dd>`); a "latest chapters" block before the full list;
  scripted links whose `href` is a `javascript:` stub with the address in `data-href` / `data-url` /
  `data-link` or in an `onclick` location assignment (`HeuristicEngine.abs` reads all of them);
  anti-copy watermarks, i.e. one short Latin token glued to the end of many paragraphs of CJK text
  (`ContentCleaner.stripWatermark`); a heading that itself contains a title separator
  ("Prologue——Mirror - Book - Site": the book is what follows the whole heading); next/previous labels
  with a verb in front ("加载下一章", "阅读下一章", "继续下一章").
- A next/previous link that points at **another site** is never a chapter. The engine drops it and sets
  `ChapterContent.nextHijacked`, which tells the fetcher the real link is still unknown.
- False positives seen and guarded against: search result pages (content-share penalty), server directory
  listings, headings that link elsewhere, and lists of books in id order ("newly added", rankings): a list
  whose titles are not chapter titles counts as contents only when its links are the page's own
  (`HeuristicEngine.ownLinks`: under the page's folder, or carrying its last name, number or query value;
  a site's front page and a page with `og:novel` data are exempt). Add a `SnifferTest` case for every new one.

### Browser

- `BrowserActivity` is `singleTask` and handles `configChanges` itself; it is never recreated on rotation.
  Returning to a live browser can put the finishing shelf above it during the window transition. `ShelfActivity.enterBrowser`
  slides the live browser over a temporary shelf image in that case. A cold launch uses the window animation.
  Returning uses a one-shot PixelCopy frame above the live shelf on API 26+, with the same timing as entry.
  `BrowserSlide` uses the system transition animation scale for both directions. At zero, skip both
  captures. Leave the window animations to Android to scale once.
  The window exit_right and shelf_reveal animations cover older devices and unavailable frames.
- `StrictSites` checks the source host. Click and automatic navigation each use their own blocklist by
  default and their own allowlist with the global switch on. Keep the two switches above the two
  blocklists and two allowlists. All lists stay accessible. Copy the former shared list into both
  blocklists once at startup and on backup restore. These are independent of novel-site ad filtering.
  Keep the same policy for redirects, popups, POSTs and link menus. Tool changes must not reload the page.
- A `Tab` has no WebView until shown (`view()`); restored and background tabs hold only `pendingUrl`.
  At most `MAX_LIVE` (6) WebViews exist; older tabs `sleep()` and reload on return.
  **Always null-check `tab.web`.**
- `Tab.url` is `""` on the start page (`isHome()`); the native start page covers the empty `webHolder`.
  `view-source:` tabs keep a synthetic URL that `onPageStarted` must not overwrite.
- Tabs report changes through `a.onTabChanged(tab)`; `refreshUi()` redraws all chrome from the current tab and
  is called very often (every progress tick), so keep it cheap. The bookmark star is cached in
  `starUrl`/`starOn`; set `starUrl = null` after changing bookmarks, `homeDirty = true` to rebuild the start page.
- `AdPageRules` keeps existing exact addresses and distinguishes host with effective port, host on all ports,
  and regular expressions. Navigation and subresource checks share an immutable compiled snapshot.
- `WebPaging` uses the visible page height for volume keys, floating controls and taps.
  `web_blank_turn` stores a string. 0 disables taps, 1 pages down anywhere on ordinary content,
  and 2, 3 or 4 sets the fraction at each edge for paging up and down.
  Migrate the old boolean before inflating settings. A previous true value selects quarters.
  The optional `web_float_down_only` hides the upper button and its spacing together.
  The displayed document handles taps on plain text and whitespace alike. Leave interactive elements,
  selected text and canceled clicks alone. `WebSpeech` uses the same text extraction as
  `ReadingView` for whole pages. Selection speech reads only the selected text. Its foreground toolbar
  navigates paragraphs, while sentence-sized utterances keep pause/resume useful without word timing.
  The page uses DOM ranges for following and CSS highlights on supporting WebViews. Both the marks and the
  system speech engine are released when the document changes, the user closes the toolbar or the browser pauses.
- `ToolsPager` translates the adjacent tool grids together. Horizontal drags cancel tile clicks.
  The header buttons use the same settling animation. Keep vertical scrolling and editing outside the pager.
- `ReadingView` owns a temporary `ArticleReader` dialog. It shares `PageView`, `ReaderDisplayPanel`
  and `ReaderPrefs` with the reader. Do not create a book, a reading place or a chapter request here.
  `reading-page.js` discovers controls without activating them. `ReadingLinks` keeps separate page and
  chapter targets in each direction. `ArticleLinks` matches visible links to displayed text offsets.
  Keep all discovered entries searchable, including those outside the article and ambiguous matches.
  Never add the link list to speech or saved text. Only a user action navigates, clicks a control or
  reloads the tab. Native link loads must enforce click and ad blocking, including on redirects.
  Keep the old reader visible during a refresh and preserve the text offset. WebView can report an HTTP
  error before the matching page start. Keep stale results out of new documents and in-place text changes.
  The separate save action imports just the displayed text and inline character images through
  `ShelfImport` and `LocalBooks`. `GlyphImages.snapshot` uses only pixels already captured in the tab.
- `FontFiles` holds imported files in the backed-up fonts directory. The browser stores an imported file
  name, a `family/` key or a `system/` file name in `web_font`, independently of `r_font`. System files resolve
  only in read-only font directories. `WebFont` uses fixed CSS families or a per-tab, single-use virtual
  resource. Keep file and content URL access restricted. Applying a font needs JavaScript and works on
  live tabs without reloading. `WebTextSize` in Settings and Tools shares the integer `text_zoom` (50–200).
  Text zoom uses WebSettings and works without JavaScript.
- The progress line is shown while `Tab.busy()`, i.e. from the moment a page is asked for (`Tab.begin`, or the
  engine reporting progress under 100), not from `onPageStarted`, which only comes once the server has
  answered; the shown value never drops under `FIRST_PROGRESS`. Reload through `Tab.reload()`, stop through
  `Tab.stop()`. `loading` keeps its old meaning (between started and finished) for sniffing and injection.
  WebView 44 can report a finished page just before the matching start. Preserve the start's document
  counter, pair the callbacks once and discard any pending finish on a new navigation, stop or teardown.
  `ArticleReaderTest` reorders those callbacks on a real page and checks a same-address reload.
- `WebFetcher` looks at a short page (under 600 characters) four more times, a second apart, before taking it;
  with an error status it is taken after one 1.5 s grace. It used to wait out the whole 25 s for either.
- Tab swipes live in `BrowserActivity.dispatchTouchEvent`: a touch that starts on `topBar` (address not being
  edited) or on `btnTabs` and moves sideways is taken from the views with a synthetic `ACTION_CANCEL`, so
  taps and long presses there keep working, and handed to `TabSwitcher` (`swipeBegin/Move/End`). Its
  carousel draws the tab pictures as cards: `open` (0..1) is how far the page has become a card, `pos` which
  card is in the middle. The switch happens only when the row has settled after release: a sleeping tab
  reloads when shown, so the tabs passed on the way must not be activated.
- On a web page, `edge_back` enables left-edge Back and right-edge Forward when forward history exists.
  `pull_refresh` needs a drag that starts at the top. After the drag has chosen a direction,
  `PageSwipeIndicator` follows its distance. The action is ready at 64dp for navigation or 136dp for refresh,
  and runs on release while ready. Retreating below the threshold, a second finger, or a touch cancellation
  cancels the action. With Android gesture navigation, the browser's edge touch areas extend inward past the
  system back gesture inset.
- Both tab views (`TabSwitcher`: grid from the tab button or a pull down on the bar, carousel from a swipe)
  are views in the activity's top-level FrameLayout, not dialogs: the page keeps its size, the carousel starts
  from the page's own rectangle, and Back is answered in `onBackPressed`. They copy the system-bar paddings
  of the fitted root. `TabThumbs.capture` takes a tab's picture (WebView or start page, drawn into a
  half-size RGB_565 bitmap) when the tab is left, when a tab view opens and in `onPause`; ordinary tabs
  also keep it in `files/tabthumbs/<id>.jpg` (not part of a backup), incognito tabs in memory only. Sleeping
  tabs hold no bitmap while no tab view is up (`release`); the views read the file when they need it.
- **Tabs after a restart (owner's request, 2026-12-15).** With `restore_tabs` off, start with one home tab
  unless an incoming intent supplies a destination. With it on, restore the last selected tab and leave
  background tabs dormant until selected. `restore_cache` takes priority over `restore_deferred`. A main-frame
  `ERR_CACHE_MISS` in cache-only mode uses the same thumbnail and Refresh button as a deferred tab, even
  with `restore_deferred` off. Keep the thumbnail intact and ignore subresource misses. Either Refresh
  button loads the address online in one tap. With neither option set, selected tabs load normally.
- The icon in front of the address is the search engine's while a search can be typed (editing, or the start
  page), and then opens `SearchEngines.pick`; on a page it is the security icon and opens the page info.
  The engine icon is the site icon the browser already has, else a letter: never fetch one.
- QR codes: `ScanActivity` returns the text, `BrowserActivity.onScanned` shows it and opens or searches only
  on the user's tap. "Read the code in this picture" (long press) fetches the picture once more through
  `Http.getBytes`: a request the user asked for.
- Long presses on the bottom bar and the reload button are data: `BarActions` holds the action ids (stored in
  the prefs `long_back` .. `long_reload`, so an id must never be renamed), their names and the settings
  dialog; `BrowserActivity.runAction` carries one out. A new action needs an id and a name there and a `case`
  in `runAction`. "none" returns false from the long-click listener, which leaves the press a tap.
- Settings are plain `SharedPreferences`, re-applied to every tab in `onResume` via `Tab.applySettings()`.
  A new switch needs: a key in `prefs.xml` (or a menu toggle), the read in `applySettings`, strings in both
  languages.
- Session: `saveTabs()` runs in `onPause`/`onSaveInstanceState` (http(s), non-incognito tabs only); an
  `install -r` or a kill without pause loses the latest state, which is expected.
- JavaScript off (globally or per site) also disables `evaluateJavascript`, so sniffing, cosmetic filtering,
  night mode and user scripts do not run there.
- Incognito tabs: no history, not saved, no cache, but **cookies are shared** (WebView limitation). Do not
  describe them as isolated.
- Browser cover capture uses the loaded image or its visible pixels. `Covers` reads the saved copy for shelf rows and book sheets. Keep cover display free of network requests.
- Site icons: `Favicons` stores WebView icons for the displayed history entry (except in incognito tabs) and never
  fetches anything itself, so it costs no request. Any new list of pages should call `Favicons.show(view, url,
  fallbackIcon, tint)` instead of drawing its own placeholder. Clearing history retains icons for bookmarks
  and home favorites.
- File access is on only so saved offline pages (`files/offline/*.mht`) can load; `Tab.isOfflinePage` gates
  both navigation and sub-requests. An HTML document opened from a file manager is streamed from its explicit
  read grant into a tab-specific virtual main-frame URL. WebView content access stays off. Keep those gates
  if you touch file handling.
- Pages never launch other apps without a user gesture **and** a confirmation dialog (`askOpenApp`).

- **Switching screens keeps the browser alive.** `BrowserActivity` holds all tabs and their history in memory.
  Avoid `finish()` and `FLAG_ACTIVITY_CLEAR_TOP` during navigation. The shelf button
  brings the shelf to the front with `FLAG_ACTIVITY_REORDER_TO_FRONT`. Back at the first web page opens
  the native home page. Back there closes the tab and returns to the most recently visited tab. The last
  home tab stays open, or opens the shelf when `last_tab_to_shelf` is enabled. `ShelfActivity` answers Back with `moveTaskToBack` while
  `BrowserActivity.alive()`. Explicit Exit (tools footer or bar action) locks the private folder and closes
  all app tasks. Keep the existing tab save and optional clear-on-exit behavior.
  An incoming address normally selects its existing tab. With `links_new_tab` on, a start tab takes
  ordinary links itself, even for an already open URL. Explicit long-press choices still apply.
  `updateChromeColor` matches both system bars and their icon contrast to the browser controls.

### Reader

- Reader system bars are independent preferences, also available in the More bottom sheet. Reserve space
  only for persistent bars during reading. Keep the status bar transparent over the full page background
  and inset the header and text. The font catalogue uses local labels and official links in
  `res/values/font_links.xml`. Keep personal-use downloads separate from open-source fonts and show their
  terms before opening the selected site. No bundled catalogue fonts or automatic requests. User imports
  are included in backups. The browser and reader share `SystemFontPicker` but keep separate choices.
  In `r_font`, a system file is stored as `system/<name>`. Local imports retain their absolute paths.
  Only imported rows allow long-press deletion. The reader can use system collections on API 26+
  and prefers the matching language and script on API 29+ when font metadata is available.
- Forward turns and scrolling report passed text through `PageView.Host.onRead`. Keep jumps and reflows out
  of that count. `reader_auto_shelf` defaults to 21000 characters, with 0 disabling automatic additions.
  Unshelved book counts survive sessions and are cleared on shelving or deletion.

- **Shown text is derived, cached text is raw.** `ReaderActivity.display()` applies glyph recognition,
  optional filler filtering and translation, text rules and script conversion. Display text lives in memory.
  Offsets (progress, bookmarks, selection, speech) refer to the shown text. After changing a rule or the
  filter call `reprocess()`.
  `FillerFilter` requires evidence of a note or promotion at the edge. Repetition, dialogue, or a
  general mention of a vote or ticket is insufficient. Keep both positive and negative cases in its tests.
- `-PofflineTranslate=true` builds the local CPU engine and bundles the MPL 2.0 Firefox en-zh model and
  two vocabularies. `app/src/offlineTranslate/model.gradle` pins their hashes. The JNI graph and tokenizer
  are specific to these files. No third-party inference library is needed. Keep the model optional,
  translation off by default per book and inference outside the chapter fetch lock. A partially translated
  chapter can be read while it grows. Do not treat its boundary as the chapter end or pass it to speech.
  Run `ORG_GRADLE_PROJECT_offlineTranslate=true sh tools/devtest.sh` to include the real-model reader tests.
- `PageView` keeps the same chapter character across window resizes and settings reflows, including when
  the character moves into the middle of a page or a landscape spread. A committed turn or scroll updates it.
- The reader menu can seek within the current layout by spread, or by viewport in scroll mode.
  The last scroll target aligns the chapter end with the bottom of the viewport. Seeking does not request a neighbour.
- The shelf animation chooser offers cover dissolve and 100° or 180° hinged openings in every build.
  `HingedOpening` transforms the live reader and projects the two faces of the cover in a sibling view.
  The expanding page's clip belongs to the reader alone so the cover's corners can extend past the paper.
- Settings are static fields of `ReaderPrefs`. Change one, then call `ReaderActivity.changed()` to save
  and apply it. `PageView.applyPrefs` reuses the text paints and lines for colour and control changes.
  A height change only paginates. Font metrics or width changes rebuild the current chapter and leave
  cached neighbour text ready for layout near a boundary. CJK justification measures each line at first
  draw or hit test. Themes are addressed by key ("b0".."b4" flat, "a<file>" papers, "c..."
  the user's), never by index.
- Tap zones: `ReaderPrefs.zones`, 9 actions row by row. The zone editor refuses a grid without a menu cell.
- `TocDrawerLayout` intercepts rightward drags in a 24dp strip extended by the system Back inset
  (`r_edge_contents`, on by default). Decide before `PageView.pickTarget` can request a chapter.
  The same drawer closes on a leftward drag. Only the panel translation and scrim alpha follow the finger.
  `prepareToc` uses the current chapters. External cache changes are checked on `App.IO` when the drawer
  is open, with chapter IDs checked against the list that was current at the start of the read.
- Selection lives in `PageView` (chapter offsets `[selA, selB)` in the current slot); the activity only shows
  the action menu (`onSelection`, hidden while a handle moves). A long press picks a word (`wordAt`,
  `BreakIterator`); a handle drag works on gaps between characters (`ChapterLayout.boundaryAt`) against the
  end that stays (`fixed`), the finger holding the handle below the line (`grabDx/grabDy`), so handles swap by
  themselves when they cross. Only a changed selection is redrawn. Held past the last or before the first
  line (`edgeDir`, `edgeStep`) a paged chapter turns its page and scrolled text moves on, inside the chapter.
  The magnifier is `android.widget.Magnifier` (API 28+, held as `Object`). Re-typesetting or a page turn by
  the reader drops the selection; in scroll mode the text can be scrolled under it.
- The search in the book keeps its state in `ReaderSheets` (`sWord`, `sHits`, `sAt`): its dialog is rebuilt
  from it, and while there are hits and no dialog the bar `sPill` floats over the page (added with
  `ReaderActivity.addOverPage`, under the menus). Hits are offsets into the shown text of the moment.
- Screen: `keepAwake()` sets `FLAG_KEEP_SCREEN_ON` and clears it N minutes after the last
  `onUserInteraction`. Break reminder: `restTick` counts foreground reading time (not while speech runs); the
  end of the break is stored in the pref `r_rest_until`, so leaving the reader does not skip it.
- `Speaker` asks for the next chapter through `onSpeakChapterEnd` after playback finishes.
  `deliver()` restarts speech when that chapter arrives. `SpeechParts` works in displayed UTF-16 offsets.
  `r_tts_split` selects sentence, comma, paragraph (default) or the current spread/scroll viewport.
  For offline book voices, `speech_buffer` prepares audio serially within this chapter until the queue
  covers eight seconds at the selected speed or holds six passages. Older voice confirmations permit two.
  Skip punctuation-only passages both when queuing and when advancing. Keep each reply highlighted separately.
  Android 7+ can supply PCM while the WAV is still being written. Keep the file path for other engines
  and finished clips. Apply speed and pitch at playback and update highlighting from playback time.
  A user can confirm a mislabelled local voice in the reader. Keep this exception in `speech_device`
  on the device, scoped to the engine and voice name, outside backups. WebSpeech also honours it.
  Fall back to direct speech for unsupported voices. Never prefetch online audio or a chapter for speech.
  Reset invalidates previous synthesis callbacks and reconnects without clearing the stop timer.
  Detach the TTS progress listener before shutdown in both the reader and browser.
  `SpeechPower` controls the foreground `SpeakService` and the optional CPU lock during playback.
  Background reading defaults on. The partial wake lock defaults off and is released on pause or stop.
- Paper backgrounds are whatever pictures lie in `assets/paper` (`.jpg`, `.jpeg`, `.webp`, `.png`): the
  folder is listed, **no file name appears in code** (owner's rule, 2026-11-16), and each file becomes a theme
  with the key `a<file>` after the five flat ones. `Backgrounds.measure` tells from the picture what it is:
  opposite edges that continue each other make a **tile** (repeated by `PageView.useBackground` with a shader
  scaled by density / `TILE_DENSITY`; only its grain is used, the colour is the theme's), anything else is a
  **sheet** (shown as it is, stretched so its four edges stay). The measurements are cached in the prefs
  file `papers` until the next install. To add a background, drop the file in and note its source and
  licence in the `LICENSE.txt` there; a tile must repeat without bands or it will be taken for a sheet.
  A user's theme stores the file name (`p`); a file that has gone leaves the theme a flat colour.
- **Timers of a view end with the view.** `PageView.onDetachedFromWindow` removes every pending callback
  (retry of a failed chapter, long press, auto page, edge step): the one-minute retry timer used to keep a
  closed reader and its chapters in memory until it fired (LeakCanary, 2026-11-25). A new `postDelayed` in a
  view or activity needs its `removeCallbacks` on the way out.
- Keyboard: `ReaderActivity.dispatchKeyEvent` -> `readerKey` takes keys before the views (a focused button
  would use up Space and Enter) and only while no menu is up; the volume keys stay in `onKeyDown`. A new
  shortcut also goes into the string `rd_keys_help` (both languages).
- Automatic reading (`ReaderActivity.startAuto` / `applyAuto`, `PageView.setAuto`): scroll mode moves the
  text at `autoSpeed` dp per second; the paged modes move a line down the page in `autoSec` seconds and draw
  the next page above it (`drawSweep`, column by column), then `commit()` without an animation. With
  `ReaderPrefs.autoSweep` off the activity's `autoTick` turns the page instead. One frame loop (`autoFrame`)
  serves both and stands still while a finger, a menu or a selection is there, or it is paused. While it runs,
  the menu zone toggles `autoPanel` (not part of `menuVisible()`, so keys and the motion go on); opening the
  real menu stops it. On the last page of a chapter the sweep requests the next chapter, the same moment
  scroll mode does (the end of the chapter is on screen), so it is not preloading.
- "Continue reading on start" (`resume_reading`, off by default): `ReaderActivity.resumeOnStart`, called by
  the shelf, opens the book in the pref `reader_last` when the shelf was started from the launcher, or was
  rebuilt as the first screen of a new process, or comes back after the user left it with Back
  (`ShelfActivity.leftByBack`: Android 12+ hides a launcher task on Back instead of ending it, so no
  `onCreate` follows). A return to the shelf after Home is not a start. It must stay behind the launcher-intent test: the shelf is
  also started by the browser and by file managers.
- Page view: a "page" is a spread of `cols` columns (2 when wide and `twoPage`); `ChapterLayout.pages` are
  columns, so every use goes through `pages(slot)`, `colLines`, `colOf`, `originY(k)`. Curl mode draws the
  turning page and the one under it into two bitmaps per turn (`prepareCurl`); when they cannot be allocated
  the turn falls back to the cover animation. Turning back is the same fold with the pages swapped.
- Justified lines (`ReaderPrefs.justify`): text with spaces between words is justified by `StaticLayout`;
  CJK text is stretched in `ChapterLayout.stretch`, which gives a line its own character positions (`Line.xs`)
  and draws it in one call with wider letter spacing. Anything that needs an x on a line must go through
  `xOf` / `offsetAt`, never through the line's `StaticLayout`.
- Leaving a book that is not on the shelf: pref `leave_unshelved` = `ask` (dialog with "do not ask again"),
  `add` or `skip`. The shelf grid counts its columns from its width (`ShelfActivity.columns`).
- Actions: tap zones and gestures share one list (`ReaderPrefs.A_*`, stored as base-36 digits). The view does
  menu / previous / next itself and hands the rest to `ReaderActivity.onAction`.
- Highlights (`Notes`) store the passage text and are re-anchored to the shown text (`Notes.ranges`); the
  activity caches the ranges per chapter in `noteRanges` and must drop them when text or notes change. A
  passage that no longer occurs (a replacement rule, script conversion) is not drawn but stays in the list.
- Statistics (`Stats`) are fed from `restTick`: reader in front, no break, not listening, a touch within
  three minutes (or auto page running).
- `Ai` is plain `HttpURLConnection` on purpose (no SDK, see ground rules). Two formats: Claude Messages
  (`x-api-key`, `anthropic-version: 2023-06-01`, text blocks only, `stop_reason: "refusal"` reported) and
  OpenAI-style chat completions. No request without a key and a tap. Summaries are cached per chapter id in
  the prefs file `reader_ai`; "ask" sends only summaries and the part of the chapter already read.
- Online voice and WebDAV are requests to servers the user entered, made only on the user's action; they are
  off while their address is empty. Keys and passwords (`ai_key`, `webdav_pass`) are never written to a backup.
- Imported books (`Book.local()`, urlKey `local:<time>`): chapters have an empty url and the cached text
  is the only copy, so `Library.clearCache` skips them and nothing may fetch for them.
- `Backup.restore` swaps the database file and all preference files under the running app: the caller must
  end the process afterwards (`ShelfActivity.restored`).
- **A process killed in the foreground never reaches `onPause`.** The system does this to every app that has
  WebView loaded whenever the WebView package is updated (exit reason `PACKAGE UPDATED`, "stop
  com.google.android.webview due to installPackageLI"; seen on the owner's phone on 2026-11-15), and it looks
  like a crash. It cannot be prevented, so nothing may depend on `onPause` alone: the reader writes the place
  inside the chapter 1.5 s after the page rests (`savePosition`), the browser writes its tab list 3 s after a
  change (`saveTabsSoon`). The reader sets `reader_front` (book id) in `onResume` and removes it in
  `onPause`. A value left behind indicates such a death. `ReaderActivity.resumeAfterKill` (called by the
  first shelf or browser of the next process) reopens that book, at most once a minute so a reader that dies on
  opening cannot lock the shelf away. Browser recovery follows the same `restore_tabs` setting as a cold start.
  Diagnose a reported "crash" with `adb shell dumpsys activity exit-info com.rc.novelreader` before looking
  for an exception.
- `Library.extendLinked` finding a chapter must be followed by moving there (`extendLinked()` in the activity
  does `jumpTo`); the reader asked for the next chapter, not for a longer list.

### Failed chapters (error pages, loading and retry)

- **An error page is never a chapter.** Three guards, all general: `Http` status >= 400 is an error (the WebView
  is still tried, anti-bot checks answer 403/503 first); `WebFetcher` returns the status of the rendered
  document (`performance` navigation entry, else `onReceivedHttpError`) and a failed load as a reason instead of
  the engine's "webpage not available" DOM, and `PageFetcher` takes a page with an error status only when it is
  sniffed as a full CHAPTER/DETAIL; `ErrorPage.looksLike` flags short pages whose heading or whole text is
  about the page itself (`ChapterContent.errorPage`), which `Library.loadChapter` refuses with a `FetchError`.
  Nothing is written for a refused page, so the same address is asked again next time.
- A chapter found through a next link is named by its page; a forced reload may rename it (the first answer
  may have been an error page). List titles only give way to a proper chapter title.
- `ReaderActivity.load(chapter, force, keep)` is the only path that fetches text for the page view. Reload puts
  the slot into LOADING (`PageView.setLoading`) and restores the old text with a toast when the fetch fails.
  `explain(Throwable)` turns an error into {plain sentence, technical detail}; use it for every fetch failure
  shown to the user. `PageFetcher.watch` (thread-local) feeds the stage line under "Loading" and under tips.
- A chapter that is loading or failed is a page like any other, drawn by `PageView.drawMessage`: its heading
  where the text will have it, then the ring (after 250 ms, so cached text never flashes one) or the failure with
  its Retry / Open in browser buttons. The buttons are drawn, not views: they turn and scroll with the page and
  are there for the *next* chapter under the current one in scroll mode too. Their boxes are kept per slot
  (`retryBox`, `webBox`, as drawn last) and hit in `onTouchEvent` before tap zones and long press
  (`buttonAt`); Retry is `retry(Slot)`, the other goes to `Host.onOpenWeb(idx)`. A tap elsewhere on the menu
  zone opens the menu as anywhere else.
- **Automatic retries and neighbouring chapter preloads share one interval while somebody reads.**
  `PageView` keeps `retryAt` per ERROR slot (previous, current, next: all were asked for by the reader or by
  preloading) and one timer (`retryDue`, `scheduleRetry`); the page shows the seconds left under the buttons.
  Each repeat is one ordinary chapter load. `Host.mayAutoRetry` is the "still reading" test: reader in front,
  no break, not an imported book, and a touch within ten minutes (or auto page / reading aloud); when it says
  no, the slot is looked at again one interval later without a request. Switch `auto_retry` under "Optional
  requests", **on by default**: the owner asked for the behaviour itself, the one exception to "defaults to
  off". The interval defaults to one minute and accepts a positive whole number of seconds. The visible
  contents drawer shows the pending preload or retry countdown on its last chapter using the reader's foreground tick.
- While the chapter on screen is loading, a forward turn does nothing (`pickTarget`): taps and the page timer
  used to walk on through the book, one request per skipped chapter. Scroll mode lets the reader back out of
  a loading chapter only into a previous one that is loaded. A chapter that failed while off screen (fetched
  ahead) is asked for again when the reader turns to it more than 5 s later. "Next" on a failed last chapter
  of a linked book retries that chapter (`onEdge`), since its page is what names the next one.
- `Library.extendLinked` re-fetches the last chapter, so the reader replaces its in-memory text afterwards and
  says "last chapter" only when the site was asked and had nothing; a failure is reported as a failure.
- When a next control returns to the contents, `nextIsToc` suppresses scripted probes. Check the book's
  saved contents URL as well. For an unnamed, uncached tail that redirects to those contents, remove
  just the placeholder and report `BOOK_END`. Keep real chapters, offsite hijacks and failures distinct.
- **The end of a linked book is a page (owner's request, 2026-11-19: one place for it, no floating tip).**
  `PageView.setTail` gives the book one page more than it has chapters; turning to it (from a READY last
  chapter; scroll mode: pulling on past the end) asks the host for chapter number `chapterCount()`, which
  `ReaderActivity.requestChapter` takes as "look for the next chapter" (`seekNext`). The outcome is shown on
  that page: the chapter (`endSeek` feeds the slot once the list has grown), the failure (repeated by
  `auto_retry`), or "last chapter" with Retry (`setError(.., false)`: not a failure, never repeated by
  itself). `page.currentIdx()` can therefore be `chapters.size()`: guard every `chapters.get(currentIdx)`;
  that page is never saved as the reading position. Further taps on it do nothing, only its button asks again.
- **A chapter's text is delivered before the search for its next link ends.** For the last chapter of a linked
  book `PageFetcher.fetch(.., needNext, Early)` reports the chapter as soon as its text is good and only the
  way on is missing; `Library.loadChapter(.., Soon)` stores it and the reader shows it, while the WebView
  goes on for up to half a minute (the reader used to sit on "loading" all that time with the text in hand).
  The load stays in `loading` until the search ends: when the reader reaches the tail page meanwhile,
  `seekAfter` waits for that answer instead of asking the site a second time.
- Reading mode reuses what the browser has: `Library.openFromChapter` stores the sniffed text also for a
  chapter that is already listed but not cached (`keepText`), and `openFromDetail` completes a partial list
  from the page at hand (`refreshToc(b, have)`) instead of fetching page one again. Each page of a split
  chapter is stored separately. Its continuation URL becomes a reader entry without fetching its text.
- The reader's connection test (`ReaderSheets.netTest`, "More") asks Bing and Google for one page each on
  the user's tap. The two addresses are the owner's request and a diagnostic only; they must never feed
  sniffing or fetching decisions.

### Human checks (CAPTCHA) and the request count (owner's request, 2026-11-24)

- **A human check is the user's to pass, never the app's to work around.** `Challenge.looksLike` (pure Java,
  `ChallengeTest`) is asked only about pages that are not what was wanted. `PageFetcher` still lets the hidden
  WebView try once (a check that passes by itself does so there, `WebFetcher` gives it ten seconds), and when
  the last page seen is still the check it throws `FetchError.CAPTCHA`. The reader shows that on the chapter's
  page with a "Verify" button in place of Retry (`PageView.setError(.., verify)`), and **does not repeat the
  request by itself** (`auto_retry` skips such a slot). `DownloadService` stops the whole job on
  `FetchError.blocked()` (a check, or status 429). Do not add solving, cookie tricks or a retry loop here.
- `VerifyWindow` (the button, and a manual contents refresh that met a check) shows the refused address in a
  visible WebView with the fetchers' user agent and the shared `CookieManager`, so the site's pass is theirs
  too. It sniffs the page every 2.5 s; once it is the chapter, `Library.keepSniffed` stores the text and the
  window closes, and the retry that follows reads the file: passing a check costs the one page the user saw.
  This is how Legado (browser window that hands the page back) and Mihon (shared cookies, "open in WebView")
  deal with it; nothing of theirs was copied.
- What the fetchers do to keep the count down (each was a real double request):
  - `PageFetcher` notes per host in the prefs file `fetch_hosts`, for a week: `r:` only the rendered page
    works (HTTP skipped; also set when the next chapter was only found by rendering, and dropped when a
    render stops working), `n:` chapters carry their next link in plain markup, so a chapter without one is
    the last and is **not** rendered and scrolled (that was two requests and ten seconds per last chapter).
  - Status 429 is never rendered. On a host where rendering an error answer gave the same error
    (`RENDER_NO_HELP`, in memory), a 404/410 or an error page is taken from the plain answer: the
    once-a-minute retry costs one request instead of two. A page with an error status that is plainly the
    chapter is taken from the plain answer too.
  - `Library.insertContinuation` records the preceding page ID so a manual catalogue refresh preserves
    discovered pages and their cached text.
  - `Library.loadChapter` holds a lock per chapter (reader and caching job share one fetch) and
    `Library.refreshToc` one per book, a second caller within 5 s taking the first one's answer (a book
    opened from its page was read twice: background completion and the reader finding no chapters).
  - The reader keeps the "nothing follows" answer of a last chapter it has just loaded (`endKnown`, ten
    minutes, used once): turning to the end page then asks nothing; its Retry button does.
  - Known and left alone: a manual refresh of a contents list spread over pages reads every page again; a
    failed chapter with `auto_retry` on is retried at the configured interval; whole-book caching follows chapters sequentially.

### Hijacked navigation (ads in place of the next chapter)

The answers are random per request, so the rule everywhere is: ask the same address again, do not conclude
"no chapter" or "end of book".

- `PageFetcher.fetch` makes up to 3 attempts (0.8 s, 1.6 s pauses) when the HTTP answer ended on another site
  (`Http.OffSite`, or a final URL on another registrable domain) or the chapter came back with `nextHijacked`.
  On the last attempt an off-site page is accepted if it really is the chapter/list asked for (moved domain).
- Reader, book without a chapter list ("linked"): reaching the end calls `Library.extendLinked`, which asks the
  last chapter's page again for its next link before saying "last chapter".
- Browser (`Tab.hijackedFrom`, novel hosts in strict mode only): a tapped same-site link whose navigation goes
  to another site is replaced by the link's own address; a server redirect from a same-site address to another
  site is re-requested up to 2 times, then allowed (a consistent redirect is the site's own: login, new domain).
- A linked book becomes a normal one through `Library.installContents`, after a list containing the URL of its
  first stored chapter has been merged. A guessed parent directory may hold unrelated books and cannot
  identify one. A manual refresh can recover the contents link from that first chapter for older shelf entries.
  A normal browser tab offers its displayed profile to `ShelfDetails`. Browser discovery requires an
  unambiguous same-site Start reading button and seeds a new linked book with just its target.
  Browser profiles keep same-site chapter addresses in profile_links, separate from the reader's chapter list.
  ProfileLinks matches a jump by confirmed profile or first chapter, rejects ambiguous ownership, and can
  insert a real next link into a gap left by a jump. Clearing browser history removes these hints.
  Catalogue parsing remains available for manual refresh and existing books. Private tabs skip profile updates.
  Nothing else may clear `linked` (doing so in `openFromDetail` froze books at the
  chapters read so far; `Library.repair` re-links those at start-up).

### Readers that continue at the bottom of the page (no "next" link)

Some readers have no next link at all: pulling up at the end of the page appends the next chapter and moves the
address bar on to it (chapter ids are not consecutive, so the address cannot be guessed). For a book without a
chapter list, `Library.loadChapter` passes `needNext` for the last known chapter; when the page then has no
next link, `WebFetcher.scrollForNext` first presses the page's own "next chapter" control (`CLICK_JS`: the
control exists but a script computes the address, e.g. `<a href="javascript:void(0)" data-type="next">`) and
watches the address for 3.5 s; then it scrolls the already loaded page to its end, fires scroll, wheel and
synthetic touch-drag events (`SCROLL_JS`; scroll events alone are not enough, such pages listen for the finger)
and checks for a next control revealed by scrolling. The probe presses a scripted control at most once and
reads newly visible links from the loaded document. A click that never yields a successor or a next link back
to a stored chapter interrupts tail caching. A page with no successor reports the last chapter reached after
the nine-second probe.

### Ad blocking

The default `adblock=false` selects `src/adblockLite/java` and `src/adblockLiteTest/java`. Lite loads
the shared hosts and cosmetic defaults, checks common ad paths and matches domain suffixes and simple
element rules. Keep scope and allow rules intact. Skip unsupported syntax without rewriting the saved text.
`-Padblock=true` selects the JNI implementation and includes `src/adblock/assets`, native libraries and
JNI keep rules. `BuildConfig.ADBLOCK` identifies the full engine. Both builds expose the browser controls,
recognise novel hosts and honour the runtime `adblock` switch. Keep `StrictSites`, local file access checks,
sniffing and chapter cleanup independent. Run the fresh-data redirect check below in either build.

The tools menu's element picker shares tap/scroll handling with the book cover picker.
It appends a domain-scoped CSS rule to My filters and reapplies the compiled rules to live pages.

1. The selected engine applies to both WebViews. The full build compiles EasyList China + EasyList alongside
   the shared hosts, manual subscriptions and the user's rules. The previous domain subscription is
   migrated locally on first edit. `files/adblock-lists.json` is replaced atomically after compilation.
2. Keep novel-site strict mode, marked pages, incognito and per-site/global switches in the request path.
3. Cosmetic filtering injects CSS after document commit. The full build adds packaged scriptlets and
   procedural actions. Keep injected CSS out of the DOM text captured by the sniffer. Full builds package the four prebuilt JNI libraries.
   Rebuild them with `tools/build-adblock.ps1` after changing the Rust crate. Keep the release JNI names.

Users can mark individual HTTP(S) pages in the tools menu. Match the address including the query
and ignoring the fragment. Apply marks to page-initiated navigations, pop-ups and subrequests.
The optional `block_popups` switch also vetoes gesture-triggered windows. Both respect site exceptions.

First-visit race: a scripted cross-site redirect that fires after page load but before the first sniff has
finished is **held** (`Tab.heldNavigation`) and dropped if the page turns out to be a novel page, carried out
otherwise. Keep this when changing sniff scheduling.

Only complete plain-domain or hosts-file lines are converted into domain blocks. ABP options, paths and
exceptions must reach the native parser intact. List updates are explicit user actions.

### Optional requests (all off by default)

| Key | What it gates | Without it |
|---|---|---|
| `auto_check_updates` | Check cached last chapters on shelf resume and while visible. `auto_check_interval` is a positive number of minutes, default 120. | Manual contents refresh in the reader |
| `preload_chapters` | Fetch one chapter per interval within `reader_distance` on each side | Fetch on a page turn. Cached neighbours still load locally. |
| `search_suggest` | completions from the search engine | local history/bookmark suggestions |
| `restore_tabs` | restoring the last session and opening the selected tab on startup | one home tab |
| `auto_retry` (**on** by default, see "Failed chapters") | Retry a failed chapter at the shared `reader_interval` while reading | Retry button on the page |
| `app_update` | startup release check, 24 h after a successful check | "Check for a new version now" in the settings |
| `app_update_preview` | include recent prereleases when checking | latest stable release |
| `app_update_fallback` | try the publisher's updates.json when the API fails | open the release page manually |

An uncached last row represents a known link waiting to be read. Skip it, local books and locked private
books. `Library.checkUpdates` checks only the cached tail of both listed and linked books. It saves a new
next link and badge together, without replacing cached text, loading the new chapter or fetching a catalogue.
Reaching the end of a listed book never refreshes the catalogue. Linked books keep their explicit end page.

Still automatic because the book cannot be read without them: the contents fetch when a legacy book has no chapters,
and the WebView retry in `PageFetcher` when
plain HTTP yields nothing usable. Whole-book caching is user-started. `cache_concurrency` allows 1 to 10
books at once (default 3). Additional books wait in submission order. Each book runs sequentially with
its own cancellation flag and slow-mode request interval. Lower limits take effect between chapters.

### App update

- Edit the library in `github-rc-updater-android/updater/`. Read the submodule's `AGENTS.md` first.
  Its root is also a standalone Android project with a sample app. The host compiles the source
  directly. When asked to publish changes, push the library commit before recording its gitlink
  in Candy Reader. Keep Candy Reader releases and the sample's releases in their own repositories.
- `:updater` is independent of the application. Keep the interface in `Updater`, with configuration and
  the browser callback in `App.onCreate`. Only the update module talks to the project release endpoints.
  Its three optional switches default to off. Automatic checks respect skips. Manual checks ignore skips.
- Use `ReleaseVersion` for release tags. `Versions` has deliberately looser rules for userscript headers.
  Only `Release` and `Catalog` select downloads. Match the edition first and device ABIs in priority order,
  then a universal build of that edition. Never choose by asset position. Only an explicit selection may
  change edition. Keep the Gradle file names, manifest metadata, tests and release tools in sync.
- `UpdateService` starts only after a user request. Keep partial files in private cache keyed by digest.
  Verify size and SHA-256, application ID, signature, release/debug status, version and identity before
  `PackageInstaller`. The same version code can be reused across editions of the same release. Increment it
  for every subsequent release, including previews. See `docs/UPDATING.md` for the publishing checklist.

### Data

- SQLite `novel.db`, **schema version 9**: `books`, `chapters`, `history`, `bookmarks`, `shelf_folders`, `reader_places`, `home_favorites`, `profile_links`.
  Books store the confirmed profile address and user-picked title and cover separately from sniffed data.
  Reader positions use chapter IDs and displayed-text offsets. Each launch updates one automatic bookmark
  per book and retains the last three launches for that book. Finishing the reader adds a separate history
  entry. Version 4 imports manual reader bookmarks from the previous `reader_marks` preferences.
  Shelf edits own a book's finished flag, rating and folder. Site refreshes must preserve them.
  `PrivateFolder.ID` (-2) reserves a built-in folder with a localized label and a salted password verifier.
  The unlock lives in memory for this session. Never show its books in All folders, or reopen private
  readers, bookmarks or history while locked. Private book files and backup ZIPs remain unencrypted.
  `BookActions` is the long-press sheet. Tapping the current star again clears the rating.
  A shelf rename sets `pickedTitle`. Match later chapters against the original `sourceTitle`.
  `BookOpening` positions the shelf snapshot and cover in screen coordinates across cutout insets.
  Capture the opaque shelf once at native size within the memory budget, then reuse it for every frame.
  On API 26+ prefer PixelCopy before launching the reader. A full-color window copy may use up to
  12 MiB and one eighth of free heap. Otherwise keep the 6 MiB RGB_565 budget and scale down if needed.
  For a hinged opening repaint only the lifted cover's slot. The software fallback needs an explicit
  round clip in `CoverView` because outlines only
  clip hardware rendering and the cell allows its children to draw outside their bounds.
  Its frame clock advances on focused pre-draws. Startup stalls must leave intermediate frames visible.
- `ShelfImport` handles pasted text and confirmed web addresses (including QR results). Use the same
  off-screen `WebFetcher` for all web imports. Persist the one rendered document without fetching
  a catalogue or neighboring chapters. `StorageActivity` handles storage access for the two manual entry
  points. `FolderActivity` lists one level at a time and stores recent paths in its private preferences.
  Deleting a recent path never touches storage. Pass just the directory and recursion flag to
  `BookScanActivity`. Its retained `BookScan` lists and filters metadata on a worker. Folder searches
  initially select all results, whole-volume searches start unselected. Only checked files reach
  `BookImport`. Keep large results and import queues out of activity result extras. Select all affects only
  visible entries, and filtered-out selections remain checked.
- Directory trimming is online-only. Register no long-click listener for local books, so accessibility
  services also omit the action. Earlier and later refer to chapter indices even in a reversed list.
  Retain the selected chapter. When removing earlier rows, preserve surviving IDs and reading offsets.
  A schema change needs a version bump and an `onUpgrade` step; `onCreate` must build the same result.
- Chapter text lives in files, not the database. Books without a contents page are "linked" books chained
  through next links (`Library.appendLinked`); they must not adopt an arbitrary list as contents.
- `Events` is the in-process bus the shelf, sheets and reader use to refresh.
- DB calls are synchronous. Small reads on the main thread are tolerated in existing code; anything that
  fetches or loops goes on `App.IO` and posts back with `App.MAIN`.

## 7. Conventions

- Comments explain constraints and reasons, not what the line does. Match the density of the file you edit.
- Threading pattern everywhere: `App.IO.execute(() -> { ...; App.MAIN.post(() -> { if (isDestroyed()) return; ... }); })`.
  Stale async results are discarded with sequence counters (`sniffSeq`, `suggestSeq`, `loadSeq`).
- Dialog callbacks from WebView (`SslErrorHandler`, `HttpAuthHandler`, `PermissionRequest`, geolocation,
  file chooser) must be answered on **every** path, including cancel and "not the current tab".
- Icons are 24dp Material vector drawables in `res/drawable/ic_*.xml`, tinted in code.
- Colours come from `res/values/styles.xml` (`brand`, `surface`, `page_bg`, `text_primary`, `text_secondary`,
  `field_bg`, `divider`, `badge`).
- Android strings: avoid apostrophes (they need escaping); a literal `%s` in a non-format string needs
  `formatted="false"`.

## 8. Before calling a change done

1. `:app:testDebugUnitTest` passes; new engine or parsing logic has a JVM test. For changes to fetching, the
   library, the reader or the browser, `sh tools/devtest.sh` passes too; before a release also
   `python tools/smoke.py` (no failed scenario, no application leak).
2. `:app:assembleDebug` is clean apart from the known deprecation noise.
3. Installed and exercised on the device against the mock site; for sniffing or ad-blocking changes also load
   `/book/88/1001.html` on **fresh data** (`pm clear`) and confirm the 2.5 s redirect is blocked and the
   reading-mode button appears.
4. `adb logcat -d -s AndroidRuntime:E` shows no crash from the app.
5. `README.md` (features, "Not included") and this file still describe reality.
6. Report what was verified on the device, what only by unit test, and what was not exercised.

## 9. Known gaps

- The test layers of 2026-11-25 ran on the test device only (Android 13, portrait 1080x1920): 50 on-device
  tests and the 14 smoke scenarios. They found and fixed: the bookmarks screen dying on a tab number that
  does not exist, a list of books in id order taken for a book, and the retry timer holding a closed reader.
  Not covered by any of them: real sites (everything runs against invented ones), the camera and QR
  screen, reading aloud, the AI assistant, WebDAV, the app update, downloads, file pickers, permission
  prompts, tablets and landscape-first devices, Android below 13, and the owner's phone. The monkey runs
  are random: a pass says little, a failure is kept with its seed in the log folder. LeakCanary only sees
  what was destroyed during the run (reader, shelf, settings screens; the browser lives as long as the app).

- The app update was run on the test device with a build that called itself 0.9 against the real 1.0 release:
  dialog at the start, manual check, download, the system's consent screens, the failure dialog (signatures
  differ), "skip this version" silencing the next automatic check. Not run: an installation that succeeds, a
  check without network, the release-page button, cancelling a download.

- The browser and reader additions of 2026-11-24 were run on the test device in portrait: the early look on a
  page whose load never ends, the reading-mode button, the tab grid, the carousel from the address bar and
  from the tab button, a restart with no request until a tab was picked, the engine drop-down, a QR code read
  from a picture in a page, the camera screen opening with a live picture, word selection, a handle drag with
  the magnifier, the page turning under a held handle, search from a selection and the folded search bar.
  Not run: a code read by the camera or from the gallery, the torch, the "custom" engine dialog, the tab
  views after a rotation or with dozens of tabs, the carousel when a tab has no picture, selection in scroll
  mode, two-page and curl layouts, handles on justified (stretched) lines, and devices below Android 9 (no
  magnifier) or below 11 (the paddings the tab views copy).

- Human checks were run on the test device against `/v/` only (check found with two requests, page with
  "Verify" and no countdown, the window, the pass, the chapter stored from the window and shown without
  another request, later chapters one request each). Not run: a real protection service, a check that passes
  by itself in the hidden WebView, the check on the end page or on a contents refresh, caching stopped by a
  check, `PageFetcher.offer` for a split chapter, and the two locks under real contention.

- The end-of-book page was run on the test device in cover mode only (`/solo/` and `/h/`: search shown on
  the page, "last chapter" with buttons, turning back, the answer taken from a load still in flight). Not run:
  a next chapter actually found from that page, the failure text there, scroll mode, reading aloud across it,
  `keepText` for a listed but uncached chapter, and the reuse of a contents page.
- Failed chapters were run on the test device against `/e/c1.html` (404 and status-200 error page refused,
  loading stages, the in-page Retry and Open in browser buttons in cover and scroll mode, also for a next
  chapter that failed under the current one). Not run there: the buttons in two-page and curl layouts, the
  repeat of a chapter that failed while fetched ahead, reload of a chapter that is already shown (old text kept
  on failure), a load that fails without any answer, "Open in browser", and the end-of-book refresh.
- Recovery after a foreground death was run with `adb shell am crash com.rc.novelreader` (the reader came back
  on its chapter above the restored browser; `run-as ... kill -9` is refused on that device). The Android 13
  reader also kept its chapter offset through rotation, display size and density changes, freeform resizing,
  split screen and a subsequent force-stop/relaunch. The browser dying in front and a
  real WebView update have not been exercised.
- `Urls.normalize` leaves the port out, so two sites on one host that differ only in the port are one site to
  the library (same books, same cached chapters). Left as it is: changing the key would orphan the books
  users have. The chaos server serves its book under another number for this reason.
- Chapters that were stored as an error page before that fix stay as they are until reloaded in the reader.
- `Library.extendLinked` (end-of-book retry) and the moved-domain acceptance in `PageFetcher` have not been run
  on a device.
- A page in the browser that has already appended several chapters by scrolling is sniffed as one chapter
  (all appended text under the first title). Reading mode should be entered before scrolling on.
- Pull-to-continue readers that append chapters without changing the address are not followed.
- Single-address web-app readers (the whole book under one URL, chapters fetched as fragments by script and
  typeset in pages) are not supported: a chapter is identified by its address everywhere (`chapters.urlKey`).
  Supporting them means driving the page's own reader in the hidden WebView and storing chapters without an
  address; calling the site's fragment API directly would be a hard-coded site.
- The Android 13 test device uses Talkify 1.1.4 with ZipVoice-distill and the default female voice.
  It reports a network requirement even in local mode. After verifying the local model, confirm this
  voice under Read aloud → Voice. Use `KEEP_TEST_VOICE=1` to retain that confirmation across test clears.
  We checked streaming, preparing the next passage, switching from PCM to a file after a long pause,
  reset after force-stopping the engine and speed changes. The book reader's passage loop, highlight,
  pause and chapter hand-over were also exercised through the online voice against a server that answers
  every request with a beep. The system-voice smoke test checks closing the reader during speech.
  The Android 13 browser imported TTF and OTF files from the system picker. Local pages displayed both,
  as well as a system font found by name and a typed 123% text size. The reader selected a system CJK
  collection and kept its font and character offset after reopening a local TXT. Importing files through
  the reader's font and background pickers remains untested on a device. The screen-off timer was
  checked only by reading the code.
- The AI assistant has never made a real request (no key at hand): only its settings dialog was opened.
  WebDAV upload/download, the word-list review cards, the night
  schedule, shake, double tap and the brightness edge are untested on a device.
- On Android 13, shared-storage permission, path search, format and size filters, sorting, rotation,
  one TXT import and a mixed EPUB, DOCX and PDF batch were checked with generated files. Removable
  storage and the pre-Android 11 permission flow remain untested.
- Simplified to traditional is one character to one character (first OpenCC candidate), so the usual
  one-to-many slips appear; no phrase table.
- Never exercised on a device: location / camera / microphone prompts, full-screen video, file upload,
  HTTP login dialog, save as PDF, add to home screen, bookmark import/export, volume-key paging in the reader.
- The reading-content template has no live-site test. The definition-list templates were tested on mock pages.
- Not implemented: `blob:` downloads, one-dimensional bar codes, page translation, bookmark folders, automatic sync,
  switching a book between source sites, an LLM-based sniffing engine, a voice per character, MOBI import.
- Author extraction fails on some real sites (5000yan, zggdwx).
