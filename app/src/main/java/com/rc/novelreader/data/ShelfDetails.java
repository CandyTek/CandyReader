package com.rc.novelreader.data;

import android.database.sqlite.SQLiteDatabase;

import com.rc.novelreader.sniff.PageResult;
import com.rc.novelreader.sniff.PageResult.ChapterRef;
import com.rc.novelreader.util.Texts;
import com.rc.novelreader.util.Urls;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Matches a displayed profile to an existing shelf entry, even when its provisional title was wrong. */
final class ShelfDetails {
    private ShelfDetails() {}

    private static boolean samePage(String a, String b) {
        return !Texts.empty(a) && !Texts.empty(b) && Urls.stripFragment(a).equals(Urls.stripFragment(b));
    }

    static Book match(PageResult page) {
        return match(page, null);
    }

    static Book unshelved(PageResult page) {
        return match(page, null, false);
    }

    private static Book match(PageResult page, List<ChapterRef> complete) {
        return match(page, complete, true);
    }

    private static Book match(PageResult page, List<ChapterRef> complete, boolean shelf) {
        if (page.type != PageResult.Type.DETAIL) return null;
        Set<String> links = new HashSet<>();
        if (complete == null) links.addAll(page.bookEntryUrls);
        if (complete == null) links.addAll(page.profileChapters);
        for (ChapterRef ref : complete == null ? page.toc : complete) links.add(Urls.stripFragment(ref.url));
        Book match = null;
        for (Book book : Db.books(shelf ? "inShelf=1" : "linked=1 AND inShelf=0", "id")) {
            if (book.local() || !Urls.sameSite(book.detailUrl, page.url)) continue;
            Chapter first = Db.firstChapter(book.id);
            boolean anchored = first != null && links.contains(Urls.stripFragment(first.url));
            if (!shelf && !anchored) continue;
            if (first != null && (complete != null || (!Library.partialContents(page) && !page.tocPreview)) && !anchored) continue;
            boolean profile = first != null && !samePage(book.detailUrl, first.url)
                    && !samePage(book.detailUrl, book.tocUrl) && samePage(page.url, book.detailUrl);
            // Older chapter-only entries sometimes stored a shared parent directory as their key.
            // It cannot identify a novel, even when the two page titles happen to agree.
            boolean knownAddress = !book.linked || (first != null && !book.urlKey.startsWith("chap:")
                    && !Urls.dirOf(first.url).equals(Urls.host(book.tocUrl) + Urls.path(book.tocUrl)));
            if (!anchored && !profile && !(knownAddress && (samePage(page.url, book.detailUrl)
                    || samePage(page.url, book.tocUrl) || samePage(page.moreTocUrl, book.tocUrl)))) continue;
            if (match != null) return null;
            match = book;
        }
        return match;
    }

    /** A profile with a separate catalogue may have no chapter links until that catalogue is opened. */
    static boolean hasUnresolvedBook(String profile) {
        for (Book b : Db.books("inShelf=1 AND linked=1", "id"))
            if (!b.local() && Urls.sameSite(b.detailUrl, profile)) return true;
        return false;
    }

    /** A passive visit may extend a list but must never delete an existing chapter, cached file or bookmark. */
    private static boolean completeList(Book book, List<Chapter> old, List<ChapterRef> list, String source) {
        if (list == null || list.isEmpty() || list.size() < old.size()) return false;
        Map<String, String> urls = new HashMap<>();
        for (ChapterRef ref : list) {
            if (!Urls.sameSite(source, ref.url) || urls.put(Urls.normalize(ref.url), Urls.stripFragment(ref.url)) != null) return false;
        }
        for (Chapter c : old) {
            if (!Urls.stripFragment(c.url).equals(urls.remove(c.urlKey))) return false;
        }
        return !book.linked || !old.isEmpty();
    }

    private static boolean contentsChanged(List<Chapter> old, List<ChapterRef> list) {
        if (old.size() != list.size()) return true;
        for (int i = 0; i < old.size(); i++) {
            Chapter c = old.get(i);
            ChapterRef ref = list.get(i);
            if (!samePage(c.url, ref.url) || (!c.title.equals(ref.title)
                    && (!Texts.isChapterTitle(c.title) || Texts.isChapterTitle(ref.title)))) return true;
        }
        return false;
    }

    /** An awaited network result must still match the same shelf book when it commits. */
    static Book apply(PageResult page, List<ChapterRef> complete, String tocUrl, long expectedId) {
        synchronized (Library.class) {
            SQLiteDatabase db = Db.get();
            db.beginTransaction();
            Book book;
            boolean changed;
            try {
                book = match(page, complete);
                if (book == null || (expectedId != 0 && book.id != expectedId)) return null;
                Chapter first = Db.firstChapter(book.id);
                boolean laterPage = page.tocPrevUrl != null || page.tocPageIndex > 0;
                boolean catalogOnly = !samePage(book.detailUrl, book.tocUrl)
                        && (samePage(page.url, book.tocUrl) || (laterPage && samePage(tocUrl, book.tocUrl)))
                        && (first == null || !samePage(first.url, book.detailUrl));
                String detail = page.url;
                if (catalogOnly || (laterPage && complete == null)) detail = book.detailUrl;
                else if (laterPage) detail = tocUrl;
                if (!catalogOnly && (!laterPage || complete != null)) Library.rememberProfile(book, detail);
                String toc = tocUrl;
                if (complete == null && Urls.sameSite(page.url, page.moreTocUrl)) toc = page.moreTocUrl;
                else if (complete == null && (page.toc.isEmpty() || page.tocPreview || laterPage)) toc = Texts.or(book.tocUrl, tocUrl);
                String title = Texts.or(page.book.title, book.title);
                if (book.pickedTitle || catalogOnly || title.matches("(?i)(全部|章节|章節|最新)?(目录|目錄|列表)|contents|table of contents|chapters"))
                    title = book.title;
                String author = Texts.or(page.book.author, book.author);
                String cover = Texts.or(Urls.resolve(page.url, page.book.cover), book.cover);
                if (book.pickedCover) cover = book.cover;
                String intro = Texts.or(page.book.intro, book.intro);
                if (catalogOnly) {
                    author = Texts.or(book.author, author);
                    cover = Texts.or(book.cover, cover);
                    intro = Texts.or(book.intro, intro);
                }
                String key = first != null && samePage(detail, first.url) ? book.urlKey : Urls.normalize(detail);
                Book owner = Db.bookByKey(key);
                if (owner != null && owner.id != book.id) key = book.urlKey;
                changed = !title.equals(book.title) || !author.equals(book.author) || !cover.equals(book.cover)
                        || !intro.equals(book.intro) || !detail.equals(book.detailUrl) || !toc.equals(book.tocUrl)
                        || !key.equals(book.urlKey);
                book.title = title;
                book.author = author;
                book.cover = cover;
                book.intro = intro;
                book.detailUrl = detail;
                book.tocUrl = toc;
                book.urlKey = key;
                List<Chapter> old = complete == null ? null : Db.chapters(book.id);
                if (completeList(book, old, complete, page.url) && (book.linked || contentsChanged(old, complete))) {
                    Library.installContents(book, complete, !book.linked && book.lastCheckAt > 0);
                    changed = true;
                } else if (changed) Db.update(book);
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            if (changed) Events.post(Events.BOOK, book.id);
            return book;
        }
    }
}
