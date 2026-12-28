package com.rc.novelreader.sniff;

import java.util.ArrayList;
import java.util.List;

/** Everything the sniffing engine learned about one page. */
public final class PageResult {
    public enum Type { NONE, DETAIL, CHAPTER }

    public static final class BookInfo {
        public String title = "";
        public String author = "";
        public String cover = "";
        public String intro = "";
    }

    public static final class ChapterRef {
        public final String title;
        public final String url;

        public ChapterRef(String title, String url) {
            this.title = title;
            this.url = url;
        }
    }

    public static final class ChapterContent {
        /** Original image URLs, indexed by the character following an object-replacement marker in text. */
        public List<String> glyphs = java.util.Collections.emptyList();
        public java.util.Map<String, String> glyphPixels = java.util.Collections.emptyMap();
        public String title = "";
        public String bookTitle = "";
        /** Cleaned text, one paragraph per line. */
        public String text = "";
        public String nextUrl;
        public String prevUrl;
        public String tocUrl;
        /** An explicit link to this book's profile, when distinct from its chapter list. */
        public String detailUrl;
        /** A parent directory inferred from the chapter URL may serve many unrelated books. */
        public boolean tocGuessed;
        /** nextUrl is a continuation page of this same chapter (paginated chapter). */
        public boolean nextInChapter;
        /** The page has a "next" control whose target is another site (an ad swapped in): fetch again for the real link. */
        public boolean nextHijacked;
        /** The next control explicitly returns to this book's contents. No scripted probe is needed. */
        public boolean nextIsToc;
        /** The text is the site's own error or "still loading" message, not a chapter (see {@link ErrorPage}). */
        public boolean errorPage;
        /** Weighted length of text (see Texts.wlen). */
        public int wlen;
    }

    public String url = "";
    public Type type = Type.NONE;
    public int chapterScore;
    public int detailScore;
    /** "heuristic" or "rule:<name>". */
    public String engine = "heuristic";

    /** Filled whenever a chapter list was found, even if type != DETAIL. */
    public BookInfo book = new BookInfo();
    public List<ChapterRef> toc = new ArrayList<>();
    /** The detected list is explicitly labelled as a preview of recent chapters. */
    public boolean tocPreview;
    /** Reading entry points explicitly identified by the book profile, not a chapter list. */
    public final List<String> bookEntryUrls = new ArrayList<>();
    /** Addresses seen on a browser profile. Identity hints only, never a contents import. */
    public final List<String> profileChapters = new ArrayList<>();
    /** Further pages of a paginated chapter list (from a page selector). */
    public List<String> tocPages = new ArrayList<>();
    /** Position of the displayed page among the selector's distinct addresses. */
    public int tocPageIndex;
    /** "Next page" of a paginated chapter list. */
    public String tocNextUrl;
    public String tocPrevUrl;
    /** Link to the complete chapter list when this page only shows part of it. */
    public String moreTocUrl;

    /** Filled whenever a main text block was found, even if type != CHAPTER. */
    public ChapterContent chapter;

    /** Share of the page's text that sits in the main text block (0..1). */
    public double contentShare;

    /** CSS selectors of what the heuristics picked; used to learn per-site rules. */
    public String contentSelector;
    public String tocSelector;

    public boolean isNovel() {
        return type != Type.NONE;
    }

    public int confidence() {
        return Math.min(100, type == Type.CHAPTER ? chapterScore : type == Type.DETAIL ? detailScore : 0);
    }
}
