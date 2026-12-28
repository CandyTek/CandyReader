package com.rc.novelreader.data;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import com.rc.novelreader.App;
import com.rc.novelreader.R;
import com.rc.novelreader.net.FetchError;
import com.rc.novelreader.net.Http;
import com.rc.novelreader.net.PageFetcher;
import com.rc.novelreader.sniff.ContentCleaner;
import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.sniff.PageResult.ChapterContent;
import com.rc.novelreader.sniff.PageResult.ChapterRef;
import com.rc.novelreader.util.Texts;
import com.rc.novelreader.util.Urls;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Book operations that tie the sniffer, the network and the database together.
 * Everything here blocks; call it off the main thread unless noted.
 */
public final class Library {
    private Library() {}

    private static final long WEEK = 7L * 24 * 3600 * 1000;

    // ------------------------------------------------------------------ files

    static File dir(long bookId) {
        return new File(App.I.getFilesDir(), "books/" + bookId);
    }

    static File file(long bookId, long chapterId) {
        return new File(dir(bookId), chapterId + ".txt");
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            for (int n; off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0; ) off += n;
            return new String(buf, 0, off, StandardCharsets.UTF_8);
        }
    }

    static void write(File f, String text) throws IOException {
        File d = f.getParentFile();
        if (d != null && !d.exists() && !d.mkdirs() && !d.exists()) throw new IOException("Cannot create " + d);
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(f)) throw new IOException("Cannot write " + f);
    }

    static void deleteDir(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        d.delete();
    }

    // ------------------------------------------------------------------ opening books from sniffed pages

    /** Creates or finds the book for a sniffed detail page. @return book id */
    public static long openFromDetail(PageResult r) {
        Book b = findOrCreateDetail(r);
        return openDetailContents(b, r);
    }

    /** Uses just the supplied document. A shelf import must not start a catalogue crawl or a chapter load. */
    public static Book importRenderedBook(PageResult page) throws IOException {
        Book book;
        if (page.type == PageResult.Type.CHAPTER && page.chapter != null && !page.chapter.errorPage
                && !Texts.empty(page.chapter.text)) {
            Chapter known = Db.chapterByKey(Urls.normalize(page.url));
            if (known != null && PrivateFolder.locked(Db.book(known.bookId))) throw new IOException(App.I.getString(R.string.sh_private));
            book = Db.book(openFromChapter(page)[0]);
        } else if (page.type == PageResult.Type.DETAIL && (!page.bookEntryUrls.isEmpty()
                || !page.toc.isEmpty() && !page.tocPreview)) {
            synchronized (Library.class) {
                book = ShelfDetails.match(page);
                if (book == null) book = Db.bookByKey(Urls.normalize(page.url));
                if (PrivateFolder.locked(book)) throw new IOException(App.I.getString(R.string.sh_private));
                if (book == null || Db.firstChapter(book.id) == null) {
                    if (!page.bookEntryUrls.isEmpty()) {
                        ProfileLinks.save(page);
                        book = Db.book(openFromReadingEntry(page));
                    } else {
                        book = findOrCreateDetail(page);
                        // An incomplete list must never replace the user's existing, longer chain.
                        if (Db.firstChapter(book.id) == null) {
                            if (!partialContents(page)) book.lastCheckAt = System.currentTimeMillis();
                            mergeChapters(book, page.toc, false);
                        }
                    }
                }
            }
        } else throw new IOException(App.I.getString(R.string.sh_not_novel));
        if (book == null || Db.firstChapter(book.id) == null) throw new IOException(App.I.getString(R.string.sh_not_novel));
        if (PrivateFolder.locked(book)) throw new IOException(App.I.getString(R.string.sh_private));
        if (!book.inShelf) setShelf(book.id, true);
        return book;
    }

    public static synchronized long openFromReadingEntry(PageResult page) {
        String entry = page.bookEntryUrls.get(0);
        android.database.sqlite.SQLiteDatabase db = Db.get();
        db.beginTransaction();
        try {
            Book b = findOrCreateDetail(page);
            if (Db.firstChapter(b.id) == null) {
                Db.insertChapter(b.id, 0, "", entry, Urls.normalize(entry));
                b.linked = true;
                b.chapterCount = 1;
                Db.update(b);
            }
            db.setTransactionSuccessful();
            return b.id;
        } finally {
            db.endTransaction();
        }
    }

    public static boolean isShelfDetail(PageResult page) {
        Book b = ShelfDetails.match(page);
        return b != null && !PrivateFolder.locked(b);
    }

    static void rememberProfile(Book book, String url) {
        if (url.equals(book.discoveredUrl)) return;
        ContentValues values = new ContentValues();
        values.put("discoveredUrl", url);
        Db.updateBook(book.id, values);
        book.discoveredUrl = url;
    }

    public static String originalPage(long id) {
        Book book = Db.book(id);
        if (book == null || book.local()) return "";
        if (!book.discoveredUrl.isEmpty()) return book.discoveredUrl;
        try (android.database.Cursor c = Db.get().rawQuery("SELECT url FROM chapters WHERE bookId=? AND idx<=?"
                + " ORDER BY idx DESC LIMIT 1", new String[]{String.valueOf(id), String.valueOf(Math.max(0, book.curIdx))})) {
            return c.moveToFirst() ? c.getString(0) : book.detailUrl;
        }
    }

    private static synchronized Book findOrCreateDetail(PageResult r) {
        String key = Urls.normalize(r.url);
        Book b = ShelfDetails.match(r);
        if (b == null) b = Db.bookByKey(key);
        if (b == null && !r.profileChapters.isEmpty()) b = ShelfDetails.unshelved(r);
        if (b == null && !r.toc.isEmpty()) {
            // A chapter-only book (including older books keyed by a shared folder) can now
            // acquire its real contents page. An exact chapter URL anchors the original chain.
            Set<String> urls = new HashSet<>();
            for (ChapterRef ref : r.toc) urls.add(Urls.normalize(ref.url));
            for (Book candidate : Db.books("linked=1", "inShelf DESC, lastReadAt DESC")) {
                if (!Urls.sameSite(candidate.detailUrl, r.url)
                        || !Texts.bare(candidate.sourceTitle).equals(Texts.bare(r.book.title))) continue;
                Chapter first = Db.firstChapter(candidate.id);
                if (first != null && urls.contains(first.urlKey)) {
                    b = candidate;
                    break;
                }
            }
        }
        if (b == null) {
            b = new Book();
            b.urlKey = key;
            b.detailUrl = r.url;
            b.tocUrl = r.url;
            b.title = Texts.or(r.book.title, Urls.host(r.url));
            b.author = r.book.author;
            b.cover = r.book.cover;
            b.intro = r.book.intro;
            b.addedAt = b.lastReadAt = System.currentTimeMillis();
            Db.insert(b);
        } else if (b.discoveredUrl.isEmpty() || !r.url.equals(b.tocUrl) || r.url.equals(b.discoveredUrl)) {
            ContentValues meta = new ContentValues();
            if (!b.pickedTitle && !Texts.empty(r.book.title)) meta.put("title", r.book.title);
            if (!Texts.empty(r.book.author)) meta.put("author", r.book.author);
            String cover = Urls.resolve(r.url, r.book.cover);
            if (!b.pickedCover && cover != null) meta.put("cover", cover);
            if (!Texts.empty(r.book.intro)) meta.put("intro", r.book.intro);
            if (meta.size() > 0) Db.updateBook(b.id, meta);
            b = Db.book(b.id);
        }
        if (b.discoveredUrl.isEmpty() || !r.url.equals(b.tocUrl)) rememberProfile(b, r.url);
        return b;
    }

    private static long openDetailContents(Book b, PageResult r) {
        // the page in the browser may show only part of the list (pagination, "all chapters" link)
        boolean partial = partialContents(r);
        if (b.linked && !partial && !r.tocPreview) {
            try {
                refreshToc(b, r, false);
            } catch (IOException ignored) {
            }
            return b.id;
        }
        if (!b.linked && !r.toc.isEmpty() && (!partial && !r.tocPreview || Db.firstChapter(b.id) == null)) {
            if (!partial && b.lastCheckAt == 0) b.lastCheckAt = System.currentTimeMillis();
            mergeChapters(b, r.toc, false);
        }
        final long id = b.id;
        if (partial) {
            App.IO.execute(() -> {
                try {
                    Book fresh = Db.book(id);
                    // the page in the browser is the first page of the list: only what it lacks is asked for
                    if (fresh != null) refreshToc(fresh, r, false);
                } catch (IOException ignored) {
                }
            });
        }
        return id;
    }

    static boolean partialContents(PageResult r) {
        return r.toc.isEmpty() || !r.tocPages.isEmpty() || r.tocNextUrl != null || r.tocPrevUrl != null || r.moreTocUrl != null;
    }

    /** Enrich an existing shelf entry from the page the user is already viewing. */
    public static void observeShelfDetail(PageResult page) {
        observeShelfDetail(page, null);
    }

    public static void observeShelfDetail(PageResult page, PageResult from) {
        if (page.type != PageResult.Type.DETAIL) return;
        ProfileLinks.save(page);
        PageResult profile = from != null && page.url.equals(from.moreTocUrl) && Urls.sameSite(from.url, page.url) ? from : page;
        boolean partial = partialContents(page) || page.tocPreview;
        Book matched = ShelfDetails.apply(partial ? page : profile, partial ? null : page.toc, page.url, 0);
        if (!partial
                || !App.prefs().getBoolean("complete_shelf_toc", false)
                || (page.moreTocUrl == null && page.tocNextUrl == null && page.tocPrevUrl == null && page.tocPages.isEmpty())) return;
        if (matched == null && !ShelfDetails.hasUnresolvedBook(page.url)) return;
        synchronized (lock(TOC_LOCKS, matched == null ? page.url.hashCode() : matched.id)) {
            Book now = matched == null ? ShelfDetails.match(page) : Db.book(matched.id);
            if (matched != null && (now == null || !now.inShelf)) return;
            if (now != null && !now.linked && System.currentTimeMillis() - now.lastCheckAt < 5000) return;
            try {
                readToc(now, page, false, profile);
            } catch (IOException ignored) {
                // Keep the visible profile and previous chapters if another contents page failed.
            }
        }
    }

    /** Creates or finds the book for a sniffed chapter page. @return {book id, chapter index} */
    public static long[] openFromChapter(PageResult r) {
        ChapterContent cc = r.chapter;
        String chKey = Urls.normalize(r.url);
        Chapter known = Db.chapterByKey(chKey);
        if (known != null) {
            keepText(known, r);
            return new long[]{known.bookId, known.idx};
        }

        Chapter jump = ProfileLinks.jump(r);
        if (jump != null) {
            keepText(jump, r);
            Events.post(Events.BOOK, jump.bookId);
            return new long[]{jump.bookId, jump.idx};
        }

        String tocUrl = cc.tocUrl;
        boolean useTocKey = tocUrl != null && !cc.tocGuessed;
        Book b = useTocKey ? Db.bookByKey(Urls.normalize(tocUrl)) : null;
        if (b != null && !cc.bookTitle.isEmpty() && !Texts.bare(b.sourceTitle).equals(Texts.bare(cc.bookTitle))
                && Urls.dirOf(r.url).equals(Urls.host(tocUrl) + Urls.path(tocUrl))) {
            // Some pages explicitly link to the same folder for every book.
            b = null;
            useTocKey = false;
        }
        if (b == null && cc.prevUrl != null) {
            // The preceding chapter can identify a real continuation, even when the site's
            // directory cannot. Never splice a new branch into the middle of an existing chain.
            Chapter prev = Db.chapterByKey(Urls.normalize(cc.prevUrl));
            if (prev != null) {
                Book owner = Db.book(prev.bookId);
                if (owner != null && owner.linked && prev.idx == owner.chapterCount - 1
                        && !cc.bookTitle.isEmpty() && Texts.bare(owner.sourceTitle).equals(Texts.bare(cc.bookTitle))) {
                    b = owner;
                }
            }
        } else if (b != null) {
            // Match the chapter against the saved list without requesting a catalogue.
            List<Chapter> chapters = Db.chapters(b.id);
            int idx = indexOf(chapters, chKey, cc.title);
            if (idx >= 0) {
                if (chapters.get(idx).urlKey.equals(chKey)) keepText(chapters.get(idx), r);
                return new long[]{b.id, idx};
            }
            if (!chapters.isEmpty() && !b.linked) return new long[]{b.id, Math.min(b.curIdx, chapters.size() - 1)};
        }
        if (b == null) {
            b = new Book();
            b.urlKey = useTocKey ? Urls.normalize(tocUrl) : "chap:" + chKey;
            b.detailUrl = Texts.or(cc.detailUrl, useTocKey ? tocUrl : r.url);
            b.tocUrl = Texts.or(tocUrl, "");
            // on a chapter page the page-level title is usually the chapter's, not the book's
            String pageTitle = Texts.bare(r.book.title).equals(Texts.bare(cc.title)) ? "" : r.book.title;
            b.title = Texts.or(cc.bookTitle, Texts.or(pageTitle, Urls.host(r.url)));
            b.linked = true;
            b.addedAt = b.lastReadAt = System.currentTimeMillis();
            Db.insert(b);
        }
        // linked mode: start the chain with the chapter the user is looking at
        List<Chapter> existing = Db.chapters(b.id);
        int idx = existing.size();
        long chId = Db.insertChapter(b.id, idx, cc.title, r.url, chKey);
        if (!cc.errorPage) {
            try {
                write(file(b.id, chId), GlyphImages.store(b.id, cc, r.url));
                ContentValues v = new ContentValues();
                v.put("cached", 1);
                Db.get().update("chapters", v, "id=?", new String[]{String.valueOf(chId)});
            } catch (IOException ignored) {
            }
            registerNext(b, chId, cc, false);
        }
        b.curIdx = idx;
        b.curOffset = 0;
        b.chapterCount = Db.count("SELECT COUNT(*) FROM chapters WHERE bookId=?", String.valueOf(b.id));
        Db.update(b);
        return new long[]{b.id, idx};
    }

    /**
     * The page open in the browser is this chapter, and the reader is about to show it: its text is stored, so
     * the site is not asked for the same page a second time. Each continuation gets its own row.
     * @return true when the text was stored
     */
    private static boolean keepText(Chapter c, PageResult r) {
        synchronized (lock(TEXT_LOCKS, c.id)) {
            Chapter current = Db.chapter(c.id);
            return current != null && keepChapterText(current, r);
        }
    }

    private static boolean keepChapterText(Chapter c, PageResult r) {
        ChapterContent cc = r.chapter;
        if (cc == null || cc.errorPage || cc.text == null || Texts.wlen(cc.text) < 2) return false;
        if (c.cached) {
            // A fresh browser snapshot can supply the missing next chapter for an older cached book.
            if (cc.nextUrl != null && !cc.nextInChapter) {
                Book b = Db.book(c.bookId);
                if (b != null && b.linked && hasSuccessor(b, cc))
                    appendLinked(b.id, c.id, cc.nextUrl, LinkSource.CHAPTER);
            }
            return false;
        }
        try {
            write(file(c.bookId, c.id), GlyphImages.store(c.bookId, cc, r.url));
        } catch (IOException e) {
            return false;
        }
        ContentValues v = new ContentValues();
        v.put("cached", 1);
        // a chapter known only from a "next" link has no name until its page is read
        String t = ContentCleaner.stripPageMark(cc.title);
        if (c.title.isEmpty() && !t.isEmpty()) v.put("title", t);
        Db.get().update("chapters", v, "id=?", new String[]{String.valueOf(c.id)});
        Book b = Db.book(c.bookId);
        if (b != null) registerNext(b, c.id, cc, false);
        if (v.containsKey("title")) Events.post(Events.BOOK, c.bookId);
        return true;
    }

    /**
     * A page the user has in front of them (the reader's verification window) turned out to be a chapter of a
     * book: its text is kept, so that showing it costs the site nothing more.
     */
    public static boolean keepSniffed(PageResult r) {
        if (r == null || r.chapter == null) return false;
        Chapter known = Db.chapterByKey(Urls.normalize(r.url));
        if (known == null || !keepText(known, r)) return false;
        Events.post(Events.CACHE, known.bookId);
        return true;
    }

    private static int indexOf(List<Chapter> chapters, String urlKey, String title) {
        for (Chapter c : chapters) if (c.urlKey.equals(urlKey)) return c.idx;
        String bare = Texts.bare(ContentCleaner.stripPageMark(title));
        if (bare.length() < 2) return -1;
        for (Chapter c : chapters) if (Texts.bare(c.title).equals(bare)) return c.idx;
        return -1;
    }

    private static void fillMeta(Book b, PageResult.BookInfo info) {
        if (b.author.isEmpty()) b.author = info.author;
        if (b.cover.isEmpty()) b.cover = info.cover;
        if (b.intro.isEmpty()) b.intro = info.intro;
        if (!b.pickedTitle && (b.title.isEmpty() || b.title.equals(Urls.host(b.detailUrl)) || b.linked)
                && !info.title.isEmpty()) b.title = info.title;
    }

    /** The last page can omit its contents link, or a script can supply the next address after sniffing. */
    private static boolean hasSuccessor(Book book, ChapterContent page) {
        if (page.nextUrl == null || page.nextIsToc) return false;
        String key = Urls.normalize(page.nextUrl);
        return !key.equals(Urls.normalize(book.tocUrl)) && !key.equals(Urls.normalize(page.tocUrl));
    }

    private static void registerNext(Book book, long sourceId, ChapterContent page, boolean verifyTail) {
        if (!hasSuccessor(book, page)) return;
        if (page.nextInChapter) insertContinuation(book.id, sourceId, page.nextUrl);
        else if (book.linked || verifyTail) appendLinked(book.id, sourceId, page.nextUrl,
                verifyTail ? LinkSource.TAIL : LinkSource.CHAPTER);
    }

    /** A catalogue usually lists only the first web page of a chapter. */
    private static synchronized void insertContinuation(long bookId, long sourceId, String url) {
        SQLiteDatabase db = Db.get();
        String key = Urls.normalize(url);
        db.beginTransaction();
        try {
            Chapter source = Db.chapter(sourceId);
            if (source == null || source.bookId != bookId || Db.count(
                    "SELECT COUNT(*) FROM chapters WHERE bookId=? AND urlKey=?", String.valueOf(bookId), key) > 0) return;
            db.execSQL("UPDATE chapters SET idx=idx+1 WHERE bookId=? AND idx>?", new Object[]{bookId, source.idx});
            long id = Db.insertChapter(bookId, source.idx + 1, "", url, key);
            db.execSQL("UPDATE chapters SET continuationOf=? WHERE id=?", new Object[]{sourceId, id});
            db.execSQL("UPDATE books SET chapterCount=chapterCount+1,curIdx=curIdx+(curIdx>?) WHERE id=?",
                    new Object[]{source.idx, bookId});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        Events.post(Events.BOOK, bookId);
    }

    private enum LinkSource { CHAPTER, TAIL, SHELF }

    /** Only the tail can grow, except for a gap verified against a displayed profile. */
    private static boolean appendLinked(long bookId, long chapterId, String nextUrl, LinkSource from) {
        String key = Urls.normalize(nextUrl);
        SQLiteDatabase db = Db.get();
        synchronized (Library.class) {
            db.beginTransaction();
            try {
                Book owner = Db.book(bookId);
                Chapter source = Db.chapter(chapterId);
                if (owner == null || (!owner.linked && from == LinkSource.CHAPTER)
                        || source == null || source.bookId != bookId) return false;
                if (key.equals(Urls.normalize(owner.tocUrl))) return false;
                if (from == LinkSource.SHELF && !shelfTail(owner, source)) return false;
                if (Db.count("SELECT COUNT(*) FROM chapters WHERE bookId=? AND urlKey=?", String.valueOf(bookId), key) > 0) return false;
                int n = Db.count("SELECT COUNT(*) FROM chapters WHERE bookId=?", String.valueOf(bookId));
                if (source.idx == n - 1) {
                    Db.insertChapter(bookId, n, "", nextUrl, key);
                    db.execSQL("UPDATE books SET chapterCount=?, linked=1 WHERE id=?", new Object[]{n + 1, bookId});
                    if (from == LinkSource.SHELF) {
                        db.execSQL("UPDATE books SET newCount=newCount+1, updatedAt=? WHERE id=?",
                                new Object[]{System.currentTimeMillis(), bookId});
                    }
                } else if (from == LinkSource.SHELF || !owner.linked || !ProfileLinks.fillGap(bookId, chapterId, nextUrl)) return false;
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
        Events.post(Events.BOOK, bookId);
        return true;
    }

    // ------------------------------------------------------------------ chapter list

    /**
     * Re-reads the chapter list from the web (following list pagination and "all chapters" links)
     * and merges it into the database. @return number of chapters that are new.
     */
    public static int refreshToc(Book b) throws IOException {
        return refreshToc(b, null, false);
    }

    /** An explicit refresh may revisit the first chapter to recover an obsolete contents address. */
    public static int refreshToc(Book b, boolean rediscover) throws IOException {
        return refreshToc(b, null, rediscover);
    }

    /** @param have the contents page as the browser shows it right now, used instead of fetching it when it has a list */
    private static int refreshToc(Book b, PageResult have, boolean rediscover) throws IOException {
        if (have == null && b.tocUrl.isEmpty()) return 0;
        // Two parts of the app can want the same list at the same moment (a book just opened from its page is
        // completed in the background while the reader, finding no chapters yet, asks too): the second waits
        // for the first and takes its answer instead of reading every page of the list again.
        synchronized (lock(TOC_LOCKS, b.id)) {
            Object[] last = TOC_DONE.get(b.id);
            if (have == null && !rediscover && last != null && System.currentTimeMillis() - (Long) last[0] < 5000) {
                if (last[1] != null) throw new IOException(((IOException) last[1]).getMessage(), (IOException) last[1]);
                Book now = Db.book(b.id);
                if (now != null) {
                    b.tocUrl = now.tocUrl;
                    b.linked = now.linked;
                }
                return 0;
            }
            try {
                int added = readToc(b, have, rediscover, null);
                TOC_DONE.put(b.id, new Object[]{System.currentTimeMillis(), null});
                return added;
            } catch (IOException e) {
                TOC_DONE.put(b.id, new Object[]{System.currentTimeMillis(), e});
                throw e;
            }
        }
    }

    private static final Object[] TOC_LOCKS = locks(16), TEXT_LOCKS = locks(64);
    /** Book id to {when its list was last read, the IOException that ended it or null}. */
    private static final Map<Long, Object[]> TOC_DONE = new java.util.concurrent.ConcurrentHashMap<>();

    private static Object[] locks(int n) {
        Object[] o = new Object[n];
        for (int i = 0; i < n; i++) o[i] = new Object();
        return o;
    }

    private static Object lock(Object[] set, long id) {
        return set[(int) ((id & 0x7fffffff) % set.length)];
    }

    private static boolean usableContentsPage(PageResult page, String origin) {
        return page.type == PageResult.Type.DETAIL && !page.toc.isEmpty() && !page.tocPreview
                && Urls.sameSite(origin, page.url);
    }

    private static int readToc(Book b, PageResult have, boolean rediscover, PageResult profile) throws IOException {
        boolean displayed = have != null;
        String detailUrl = have == null ? b.tocUrl : have.url;
        if (rediscover && b.linked) {
            Chapter first = Db.firstChapter(b.id);
            // Legacy linked books used the parent directory as their key. On a contents
            // refresh, recover the actual contents link from the chapter that started the book.
            if (first != null && Urls.dirOf(first.url).equals(Urls.host(b.tocUrl) + Urls.path(b.tocUrl))) {
                try {
                    PageResult start = PageFetcher.fetch(first.url, b.detailUrl, true);
                    if (start.chapter != null && !start.chapter.tocGuessed && Urls.sameSite(first.url, start.chapter.tocUrl))
                        detailUrl = start.chapter.tocUrl;
                } catch (IOException ignored) {
                    // The stored contents page may still be usable.
                }
            }
        }
        PageResult r = displayed ? have : PageFetcher.fetch(detailUrl, b.detailUrl, false);
        PageResult.BookInfo info = r.book;
        String tocUrl = detailUrl;
        if (r.moreTocUrl != null && (displayed || r.toc.size() < 40)) {
            try {
                if (displayed && !Urls.sameSite(detailUrl, r.moreTocUrl)) return 0;
                PageResult more = PageFetcher.fetch(r.moreTocUrl, detailUrl, false);
                if (displayed && (!usableContentsPage(more, detailUrl) || more.moreTocUrl != null)) return 0;
                if (displayed || more.toc.size() > r.toc.size()) {
                    tocUrl = r.moreTocUrl;
                    r = more;
                }
            } catch (IOException ignored) {
                if (displayed) return 0;
            }
        }
        List<List<ChapterRef>> pages = new ArrayList<>();
        pages.add(r.toc);
        Set<String> seenPages = new HashSet<>();
        seenPages.add(Urls.normalize(tocUrl));
        Set<String> seenChapters = new HashSet<>();
        for (ChapterRef c : r.toc) seenChapters.add(Urls.normalize(c.url));
        if (!r.tocPages.isEmpty()) {
            for (String p : r.tocPages) {
                if (displayed && (!Urls.sameSite(detailUrl, p) || pages.size() >= 400)) return 0;
                if (pages.size() >= 400 || !seenPages.add(Urls.normalize(p))) continue;
                PageResult part = PageFetcher.fetch(p, tocUrl, false);
                if (displayed && !usableContentsPage(part, detailUrl)) return 0;
                List<ChapterRef> fresh = fresh(part.toc, seenChapters);
                if (!fresh.isEmpty()) pages.add(fresh);
            }
            if (r.tocPageIndex > 0 && pages.size() == r.tocPages.size() + 1) {
                pages.add(r.tocPageIndex, pages.remove(0));
                tocUrl = r.tocPages.get(0);
            }
        } else {
            String next = r.tocNextUrl;
            String ref = tocUrl;
            String prev = r.tocPrevUrl;
            while (prev != null) {
                if (pages.size() >= 400 || !Urls.sameSite(detailUrl, prev) || !seenPages.add(Urls.normalize(prev))) return 0;
                PageResult earlier = PageFetcher.fetch(prev, tocUrl, false);
                if (!usableContentsPage(earlier, detailUrl)) return 0;
                pages.add(0, fresh(earlier.toc, seenChapters));
                tocUrl = prev;
                prev = earlier.tocPrevUrl;
            }
            while (next != null && pages.size() < 400 && seenPages.add(Urls.normalize(next))) {
                if (displayed && !Urls.sameSite(detailUrl, next)) return 0;
                PageResult p = PageFetcher.fetch(next, ref, false);
                if (displayed && !usableContentsPage(p, detailUrl)) return 0;
                List<ChapterRef> fresh = fresh(p.toc, seenChapters);
                if (fresh.isEmpty()) break;
                pages.add(fresh);
                ref = next;
                next = p.tocNextUrl;
            }
            if (displayed && next != null) return 0;
        }
        // newest-first paginated lists: every page is already flipped, so flip the page order too
        if (pages.size() >= 2) {
            int a = firstNumber(pages.get(0)), z = firstNumber(pages.get(pages.size() - 1));
            if (a >= 0 && z >= 0 && z < a) java.util.Collections.reverse(pages);
        }
        List<ChapterRef> list = new ArrayList<>();
        for (List<ChapterRef> p : pages) list.addAll(p);
        if (list.isEmpty()) throw new IOException("No chapter list found");
        if (profile != null) {
            ShelfDetails.apply(profile, list, tocUrl, b == null ? 0 : b.id);
            return 0;
        }

        Book fresh = Db.book(b.id);
        if (fresh == null) return 0;
        List<Chapter> old = Db.chapters(b.id);
        if (fresh.linked && !old.isEmpty()) {
            // The contents URL of a linked book is often only a guess (the parent directory), so the
            // page must contain the chapter that started the chain. A generic title such as
            // "Chapter 1" (or a later entry in an already mixed chain) cannot identify the book.
            if (r.type != PageResult.Type.DETAIL) return 0;
            boolean found = false;
            for (ChapterRef c : list) {
                if (Urls.normalize(c.url).equals(old.get(0).urlKey)) {
                    found = true;
                    break;
                }
            }
            if (!found) return 0;
            boolean separateProfile = !fresh.detailUrl.equals(fresh.tocUrl) && !fresh.detailUrl.equals(old.get(0).url)
                    && detailUrl.equals(fresh.tocUrl);
            String key = Urls.normalize(separateProfile ? fresh.detailUrl : detailUrl);
            Book owner = Db.bookByKey(key);
            if (owner == null || owner.id == fresh.id) fresh.urlKey = key;
            if (!separateProfile) fresh.detailUrl = detailUrl;
        }
        fillMeta(fresh, info);
        fresh.tocUrl = tocUrl;
        // chapters only count as "new" once the complete list has been seen before
        boolean established = fresh.lastCheckAt > 0 && !fresh.linked;
        int added = installContents(fresh, list, established);
        b.tocUrl = fresh.tocUrl;
        b.linked = false;
        return added;
    }

    /** Call only after verifying that the complete list belongs to this book. */
    static int installContents(Book book, List<ChapterRef> list, boolean established) {
        book.linked = false;
        book.lastCheckAt = System.currentTimeMillis();
        return mergeChapters(book, list, established);
    }

    private static List<ChapterRef> fresh(List<ChapterRef> in, Set<String> seen) {
        List<ChapterRef> out = new ArrayList<>();
        for (ChapterRef c : in) if (seen.add(Urls.normalize(c.url))) out.add(c);
        return out;
    }

    /** Keep discovered pages with their source when the user refreshes a catalogue. */
    private static List<ChapterRef> includeContinuations(long bookId, List<ChapterRef> catalogue, Map<String, Chapter> saved) {
        Map<Long, ChapterRef> following = new HashMap<>();
        try (android.database.Cursor rows = Db.get().rawQuery(
                "SELECT continuationOf,title,url FROM chapters WHERE bookId=? AND continuationOf>0 ORDER BY idx",
                new String[]{String.valueOf(bookId)})) {
            while (rows.moveToNext()) following.put(rows.getLong(0), new ChapterRef(rows.getString(1), rows.getString(2)));
        }
        if (following.isEmpty()) return catalogue;
        Set<String> seen = new HashSet<>();
        for (ChapterRef entry : catalogue) seen.add(Urls.normalize(entry.url));
        List<ChapterRef> result = new ArrayList<>();
        for (ChapterRef entry : catalogue) {
            result.add(entry);
            Chapter at = saved.get(Urls.normalize(entry.url));
            while (at != null) {
                ChapterRef next = following.get(at.id);
                if (next == null || !seen.add(Urls.normalize(next.url))) break;
                result.add(next);
                at = saved.get(Urls.normalize(next.url));
            }
        }
        return result;
    }

    private static int firstNumber(List<ChapterRef> page) {
        for (ChapterRef c : page) {
            int n = Texts.chapterNumber(c.title);
            if (n >= 0) return n;
        }
        return -1;
    }

    /**
     * Replaces a book's chapter list, keeping rows (and their cached text) whose URL is still present.
     * Saves the book row as well. @return number of added chapters (0 unless countNew).
     */
    private static synchronized int mergeChapters(Book b, List<ChapterRef> list, boolean countNew) {
        SQLiteDatabase db = Db.get();
        int added = 0, newCur = -1, titleCur = -1;
        db.beginTransaction();
        try {
            Book now = Db.book(b.id);
            if (now == null) return 0;
            b.curIdx = now.curIdx;
            b.curOffset = now.curOffset;
            b.newCount = now.newCount;
            b.updatedAt = now.updatedAt;
            List<Chapter> old = Db.chapters(b.id);
            Map<String, Chapter> byKey = new HashMap<>();
            for (Chapter c : old) byKey.put(c.urlKey, c);
            Chapter current = old.isEmpty() ? null : old.get(Math.max(0, Math.min(b.curIdx, old.size() - 1)));
            String curKey = current == null ? null : current.urlKey;
            String curTitle = current == null ? "" : Texts.bare(current.title);
            Set<Long> kept = new HashSet<>();
            int idx = 0;
            list = includeContinuations(b.id, list, byKey);
            for (ChapterRef ref : list) {
                String key = Urls.normalize(ref.url);
                Chapter c = byKey.get(key);
                if (c != null && kept.contains(c.id)) continue;
                if (c != null) {
                    kept.add(c.id);
                    // never trade a real chapter title for a worse one (file names, bare numbers)
                    boolean keepTitle = Texts.isChapterTitle(c.title) && !Texts.isChapterTitle(ref.title);
                    String title = keepTitle ? c.title : ref.title;
                    if (c.idx != idx || !c.title.equals(title)) {
                        ContentValues v = new ContentValues();
                        v.put("idx", idx);
                        v.put("title", title);
                        db.update("chapters", v, "id=?", new String[]{String.valueOf(c.id)});
                    }
                } else {
                    Db.insertChapter(b.id, idx, ref.title, ref.url, key);
                    added++;
                }
                if (key.equals(curKey)) newCur = idx;
                if (titleCur < 0 && curTitle.length() >= 2 && Texts.bare(ref.title).equals(curTitle)) titleCur = idx;
                idx++;
            }
            for (Chapter c : old) {
                if (kept.contains(c.id)) continue;
                db.delete("chapters", "id=?", new String[]{String.valueOf(c.id)});
                file(b.id, c.id).delete();
            }
            if (!old.isEmpty()) {
                int cur = newCur >= 0 ? newCur : titleCur >= 0 ? titleCur : Math.min(b.curIdx, idx - 1);
                if (cur != b.curIdx && newCur < 0) b.curOffset = 0;
                b.curIdx = Math.max(0, cur);
            }
            b.chapterCount = idx;
            b.lastChapter = list.isEmpty() ? "" : list.get(list.size() - 1).title;
            if (!countNew) added = 0;
            if (added > 0) {
                b.newCount += added;
                b.updatedAt = System.currentTimeMillis();
            }
            ContentValues values = Db.values(b);
            values.remove("inShelf");
            values.remove("pinned");
            values.remove("addedAt");
            values.remove("lastReadAt");
            Db.updateBook(b.id, values);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (!db.inTransaction()) Events.post(Events.BOOK, b.id);
        return added;
    }

    // ------------------------------------------------------------------ chapter text

    /** Cached text of a chapter, or null when it is not cached. Cheap enough for the main thread. */
    public static String cachedText(Chapter c) {
        File f = file(c.bookId, c.id);
        if (!f.exists()) return null;
        try {
            return read(f);
        } catch (IOException e) {
            return null;
        }
    }

    /** Returns the chapter text, downloading and caching it when needed (merging paginated chapters). */
    public static String loadChapter(Book b, Chapter c, boolean force) throws IOException {
        return loadChapter(b, c, force, null);
    }

    /** Receives the text of a chapter before {@link #loadChapter} returns. */
    public interface Soon {
        /** Called once at most, on the loading thread. */
        void onText(String text);
    }

    /**
     * @param soon the last chapter of a book without a chapter list is also asked where the book goes on, which
     *             can take much longer than the text: soon gets the text (already stored) when that search begins.
     */
    public static String loadChapter(final Book b, final Chapter c, boolean force, final Soon soon) throws IOException {
        final File f = file(b.id, c.id);
        if ((!force || b.local()) && f.exists()) return read(f);
        if (b.local()) throw new IOException("The text of this imported book is missing");
        // The reader and a caching job can reach the same chapter together: one of them fetches, the other
        // waits and reads what was stored.
        synchronized (lock(TEXT_LOCKS, c.id)) {
            if (!force && f.exists()) return read(f);
            if (Db.chapter(c.id) == null) throw new IOException("Chapter was removed");
            if (force) PageFetcher.forget(c.url);
            return fetchChapter(b, c, force, soon, f, false);
        }
    }

    private static String chapterReferer(Book b, Chapter c) {
        Chapter previous = c.idx > 0 ? Db.chapterAt(b.id, c.idx - 1) : null;
        return previous != null ? previous.url : Texts.or(b.tocUrl, b.detailUrl);
    }

    private static String fetchChapter(final Book b, final Chapter c, boolean force, final Soon soon, final File f, boolean verifyTail) throws IOException {
        String referer = chapterReferer(b, c);
        // a book without a chapter list learns of the next chapter only from the last one's page
        boolean needNext = verifyTail || b.linked && c.idx == Db.count("SELECT COUNT(*) FROM chapters WHERE bookId=?", String.valueOf(b.id)) - 1;
        final boolean[] told = {false};
        PageFetcher.Early early = !needNext || (soon == null && !verifyTail) ? null : r -> {
            ChapterContent e = r.chapter;
            if (told[0] || e == null || e.errorPage || e.nextInChapter || Texts.wlen(e.text) < 2) return;
            if (soon == null && c.cached && f.isFile()) return;
            String first;
            try {
                first = GlyphImages.store(b.id, e, r.url);
                write(f, first);
            } catch (IOException x) {
                return;
            }
            told[0] = true;
            ContentValues v = new ContentValues();
            v.put("cached", 1);
            String t = ContentCleaner.stripPageMark(e.title);
            if (c.title.isEmpty() && !t.isEmpty()) {
                v.put("title", t);
                c.title = t;
            }
            Db.get().update("chapters", v, "id=?", new String[]{String.valueOf(c.id)});
            c.cached = true;
            if (soon != null) soon.onText(first);
        };
        String contents = needNext && c.idx > 0 && !c.cached && c.title.isEmpty() && Urls.sameSite(c.url, b.tocUrl)
                ? Urls.normalize(b.tocUrl) : null;
        PageResult r;
        try {
            if (contents != null && contents.equals(c.urlKey)) throw new Http.ToContents();
            r = PageFetcher.fetch(c.url, referer, true, needNext, early, verifyTail || force && needNext, contents);
        } catch (Http.ToContents end) {
            if (repairContentsLink(c.id, contents)) throw end;
            throw new FetchError(FetchError.NO_TEXT, 0, null);
        }
        ChapterContent cc = r.chapter;
        if (cc == null) throw new FetchError(FetchError.NO_TEXT, 0, null);
        if (cc.errorPage) throw new FetchError(FetchError.ERROR_PAGE, 0, cc.title);
        if ((verifyTail || force && needNext) && cc.nextHijacked) throw new FetchError(FetchError.OFFSITE, 0, "");
        String title = ContentCleaner.stripPageMark(cc.title);
        String body = GlyphImages.store(b.id, cc, r.url);
        if (Texts.wlen(body) < 2) throw new FetchError(FetchError.NO_TEXT, 0, null);
        write(f, body);
        ContentValues v = new ContentValues();
        v.put("cached", 1);
        // A chapter found through a "next" link is named by its page, so loading it again may rename it (the first
        // answer may have been something else). A title from a chapter list only gives way to a proper one.
        boolean rename = force && title != null && !title.equals(c.title)
                && (b.linked || (!Texts.isChapterTitle(c.title) && Texts.isChapterTitle(title)));
        if ((c.title.isEmpty() || rename) && title != null && !title.isEmpty()) {
            v.put("title", title);
            c.title = title;
        }
        Db.get().update("chapters", v, "id=?", new String[]{String.valueOf(c.id)});
        c.cached = true;
        registerNext(b, c.id, cc, verifyTail);
        if (verifyTail && hasSuccessor(b, cc) && Db.chapterAt(b.id, c.idx + 1) == null)
            throw new IOException(App.I.getString(R.string.cache_next_unresolved));
        return body;
    }

    // ------------------------------------------------------------------ shelf maintenance

    public static int autoShelfThreshold() {
        try {
            int chars = Integer.parseInt(App.prefs().getString("reader_auto_shelf", "21000"));
            if (chars >= 0) return chars;
        } catch (NumberFormatException ignored) {}
        return 21000;
    }

    public static boolean renameBook(long bookId, String name) {
        name = name.trim();
        if (name.isEmpty()) return false;
        ContentValues v = new ContentValues();
        v.put("pickedTitle", name);
        if (Db.updateBook(bookId, v) == 0) return false;
        Events.post(Events.BOOK, bookId);
        return true;
    }

    public static void setShelf(long bookId, boolean in) {
        ContentValues v = new ContentValues();
        v.put("inShelf", in ? 1 : 0);
        if (in) v.put("addedAt", System.currentTimeMillis());
        Db.updateBook(bookId, v);
        App.prefs().edit().remove("unshelved_chars_" + bookId).apply();
        Events.post(Events.SHELF, bookId);
    }

    public static boolean saveProgress(long bookId, int idx, int offset) {
        ContentValues v = new ContentValues();
        v.put("curIdx", idx);
        v.put("curOffset", offset);
        v.put("lastReadAt", System.currentTimeMillis());
        v.put("newCount", 0);
        return Db.updateBook(bookId, v) != 0;
    }

    /** Save a loading or failed chapter without creating a bookmark, even if its index just moved. */
    public static void saveProgress(Chapter chapter, int offset) {
        Db.get().execSQL("UPDATE books SET curIdx=(SELECT idx FROM chapters WHERE id=?),curOffset=?,lastReadAt=?,newCount=0"
                + " WHERE id=? AND EXISTS(SELECT 1 FROM chapters WHERE id=? AND bookId=books.id)",
                new Object[]{chapter.id, offset, System.currentTimeMillis(), chapter.bookId, chapter.id});
    }

    public static int readerInterval(long bookId) {
        int override = App.prefs().getInt("reader_interval_" + bookId, 0);
        if (override > 0) return override;
        try {
            int global = Integer.parseInt(App.prefs().getString("reader_interval", "60"));
            if (global > 0) return global;
        } catch (NumberFormatException ignored) {}
        return 60;
    }

    public static void setReaderInterval(long bookId, int seconds) {
        String key = "reader_interval_" + bookId;
        if (seconds > 0) App.prefs().edit().putInt(key, seconds).apply();
        else App.prefs().edit().remove(key).apply();
    }

    public static void deleteBook(long bookId) {
        SQLiteDatabase db = Db.get();
        db.delete("chapters", "bookId=?", new String[]{String.valueOf(bookId)});
        db.delete("books", "id=?", new String[]{String.valueOf(bookId)});
        setReaderInterval(bookId, 0);
        App.prefs().edit().remove("unshelved_chars_" + bookId).remove("reader_en_zh_" + bookId).apply();
        deleteDir(dir(bookId));
        Events.post(Events.SHELF, bookId);
    }

    public static void clearCache(long bookId) {
        Book b = Db.book(bookId);
        // an imported book has no source to fetch the text from again
        if (b != null && b.local()) return;
        Db.get().execSQL("UPDATE chapters SET cached=0 WHERE bookId=?", new Object[]{bookId});
        deleteDir(dir(bookId));
        Events.post(Events.CACHE, bookId);
    }

    /** A known successor already has a row. An uncached last row is a link still waiting to be read. */
    private static boolean shelfTail(Book book, Chapter last) {
        return book != null && book.inShelf && !book.local() && !PrivateFolder.locked(book)
                && last != null && last.bookId == book.id && last.idx == book.chapterCount - 1
                && last.cached && file(book.id, last.id).isFile() && !Urls.host(last.url).isEmpty();
    }

    /** Inspect just the last page. Never replace cached text, follow the link or refresh the catalogue. */
    public static int checkUpdates() {
        int total = 0;
        for (long id : Db.cachedShelfTails()) {
            synchronized (lock(TEXT_LOCKS, id)) {
                // A reader or cache job may have found the link while we waited.
                if (!App.prefs().getBoolean("auto_check_updates", false)) break;
                Chapter last = Db.chapter(id);
                if (last == null) continue;
                Book book = Db.book(last.bookId);
                if (!shelfTail(book, last)) continue;
                try {
                    PageFetcher.forget(last.url);
                    PageResult page = PageFetcher.fetch(last.url, chapterReferer(book, last), true);
                    ChapterContent cc = page.chapter;
                    if (page.type != PageResult.Type.CHAPTER || cc == null || cc.errorPage || cc.nextHijacked || cc.nextInChapter
                            || !hasSuccessor(book, cc) || !Urls.sameSite(last.url, cc.nextUrl)) continue;
                    if (appendLinked(book.id, last.id, cc.nextUrl, LinkSource.SHELF)) total++;
                } catch (IOException ignored) {
                    // Leave this book untouched until the next scheduled check.
                }
            }
        }
        return total;
    }

    /**
     * The user tried to read past the last known chapter of a book that grows link by link: asks the last
     * chapter's page again for its next link (it may have been an ad the first time, or the chapter is new).
     * @return true when a chapter was added.
     */
    public static boolean extendLinked(Book b) throws IOException {
        Book fresh = Db.book(b.id);
        if (fresh == null || !fresh.linked) return false;
        Chapter last = Db.chapterAt(b.id, fresh.chapterCount - 1);
        return last != null && last.cached && cacheTail(fresh, last);
    }

    /** Read the tail and discover its successor, including when the site's contents stopped early. */
    public static boolean cacheTail(Book b, Chapter last) throws IOException {
        synchronized (lock(TEXT_LOCKS, last.id)) {
            Chapter current = Db.chapter(last.id);
            if (current == null || b.local()) throw new IOException("Chapter is unavailable");
            if (Db.chapterAt(b.id, current.idx + 1) != null) {
                loadChapter(b, current, false);
                return true;
            }
            if (current.cached) PageFetcher.forget(current.url);
            fetchChapter(b, current, current.cached, null, file(b.id, current.id), true);
            return Db.chapterAt(b.id, current.idx + 1) != null;
        }
    }

    /** Keep the selected chapter as the new end of the known chain. No network access. */
    public static void clearFollowing(Chapter selected) {
        trimChapters(selected, false);
    }

    /** Drop the earlier part of the book, retaining the identity and cached text of every survivor. */
    public static void clearPreceding(Chapter selected) {
        trimChapters(selected, true);
    }

    private static void trimChapters(Chapter selected, boolean before) {
        List<Chapter> removed;
        synchronized (lock(TOC_LOCKS, selected.bookId)) {
            synchronized (lock(TEXT_LOCKS, selected.id)) {
                synchronized (Library.class) {
                    SQLiteDatabase db = Db.get();
                    db.beginTransaction();
                    try {
                        Book b = Db.book(selected.bookId);
                        Chapter anchor = Db.chapter(selected.id);
                        if (b == null || b.local() || anchor == null || anchor.bookId != b.id) return;
                        List<Chapter> chapters = Db.chapters(b.id);
                        if (before && anchor.idx == 0) return;
                        removed = before ? chapters.subList(0, anchor.idx) : chapters.subList(anchor.idx + 1, chapters.size());
                        db.delete("chapters", before ? "bookId=? AND idx<?" : "bookId=? AND idx>?",
                                new String[]{String.valueOf(b.id), String.valueOf(anchor.idx)});
                        ContentValues v = new ContentValues();
                        int count = chapters.size() - removed.size();
                        v.put("chapterCount", count);
                        if (before) {
                            db.execSQL("UPDATE chapters SET idx=idx-? WHERE bookId=?", new Object[]{anchor.idx, b.id});
                            // A split-page continuation may now be the first page in its own right.
                            db.execSQL("UPDATE chapters SET continuationOf=0 WHERE id=?", new Object[]{anchor.id});
                            v.put("curIdx", Math.max(0, b.curIdx - anchor.idx));
                            if (b.curIdx < anchor.idx) v.put("curOffset", 0);
                            v.put("newCount", Math.min(count, b.newCount));
                        } else {
                            v.put("linked", 1);
                            v.put("lastChapter", anchor.title);
                            v.put("newCount", 0);
                            if (b.curIdx > anchor.idx) {
                                v.put("curIdx", anchor.idx);
                                v.put("curOffset", 0);
                            }
                        }
                        Db.updateBook(b.id, v);
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
                    }
                    TOC_DONE.remove(selected.bookId);
                    if (!before) PageFetcher.forget(selected.url);
                }
            }
        }
        // Let any fetch already writing a removed row finish before deleting its file.
        for (Chapter c : removed) {
            synchronized (lock(TEXT_LOCKS, c.id)) {
                file(c.bookId, c.id).delete();
                PageFetcher.forget(c.url);
            }
        }
        Events.post(Events.BOOK, selected.bookId);
    }

    /**
     * Books that an older version unlinked without ever merging a chapter list (mergeChapters always sets
     * lastChapter) were frozen at the chapters read so far: let them grow again. Runs at app start.
     */
    public static void repair() {
        try {
            Db.get().execSQL("UPDATE books SET linked=1 WHERE linked=0 AND lastCheckAt=0"
                    + " AND IFNULL(lastChapter,'')='' AND chapterCount>0");
            // Older builds could save an unnamed contents link as an unread last chapter.
            // Leave named chapters, cached text and real pending chapters alone.
            List<Long> candidates = new ArrayList<>();
            try (android.database.Cursor c = Db.get().rawQuery("SELECT c.id,c.urlKey,b.tocUrl FROM books b JOIN chapters c"
                    + " ON c.bookId=b.id AND c.idx=b.chapterCount-1 WHERE b.linked=1 AND b.chapterCount>1"
                    + " AND b.urlKey NOT LIKE 'local:%' AND b.tocUrl<>'' AND c.cached=0 AND c.title=''", null)) {
                while (c.moveToNext()) {
                    if (Urls.normalize(c.getString(2)).equals(c.getString(1))) candidates.add(c.getLong(0));
                }
            }
            for (long id : candidates) repairContentsLink(id, null);
        } catch (RuntimeException ignored) {
        }
    }

    private static boolean repairContentsLink(long chapterId, String redirectedTo) {
        synchronized (lock(TEXT_LOCKS, chapterId)) {
            SQLiteDatabase db = Db.get();
            long bookId;
            db.beginTransaction();
            try {
                Chapter last = Db.chapter(chapterId);
                if (last == null || last.idx <= 0 || last.cached || !last.title.isEmpty()
                        || file(last.bookId, chapterId).exists()) return false;
                bookId = last.bookId;
                Book b = Db.book(bookId);
                if (b == null || !b.linked || b.local() || b.chapterCount != last.idx + 1 || b.tocUrl.isEmpty()
                        || !Urls.normalize(b.tocUrl).equals(redirectedTo == null ? last.urlKey : redirectedTo)) return false;
                db.delete("chapters", "id=?", new String[]{String.valueOf(chapterId)});
                db.execSQL("UPDATE books SET chapterCount=?,newCount=MAX(0,newCount-1),"
                                + "curOffset=CASE WHEN curIdx>=? THEN 0 ELSE curOffset END,curIdx=MIN(curIdx,?) WHERE id=?",
                        new Object[]{last.idx, last.idx, last.idx - 1, bookId});
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            Events.post(Events.BOOK_END, bookId);
            return true;
        }
    }

    /** Drops books that were only peeked at (never shelved) and not opened for a week. */
    public static void cleanup() {
        repair();
        try {
            long limit = System.currentTimeMillis() - WEEK;
            for (Book b : Db.books("inShelf=0 AND lastReadAt<" + limit, null)) deleteBook(b.id);
        } catch (RuntimeException ignored) {
        }
    }

    /** Writes all cached chapters as one text file. @return number of chapters written. */
    public static int exportTxt(Book b, OutputStream out) throws IOException {
        int n = 0;
        try (Writer w = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            w.write(b.title + "\n");
            if (!b.author.isEmpty()) w.write(b.author + "\n");
            w.write("\n");
            for (Chapter c : Db.chapters(b.id)) {
                String text = cachedText(c);
                if (text == null) continue;
                if (text.indexOf(GlyphImages.OBJECT) >= 0) {
                    // Plain TXT can carry a recognized character or an object placeholder.
                    text = GlyphOcr.substitute(b.id, text).replaceAll("\\uFFFC[\\uE000-\\uF8FF]", "\uFFFC");
                }
                w.write("\n" + c.displayTitle() + "\n\n");
                for (String p : text.split("\n")) w.write("    " + p + "\n");
                n++;
            }
        }
        return n;
    }
}
