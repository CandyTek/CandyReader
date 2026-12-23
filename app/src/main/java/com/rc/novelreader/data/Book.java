package com.rc.novelreader.data;

public final class Book {
    public long id;
    /** Identity: normalised contents-page URL, or "chap:<url>" for books known only by a chapter. */
    public String urlKey = "";
    public String title = "";
    /** A user label must not change how a chapter is matched to its source. */
    String sourceTitle = "";
    public String author = "";
    public String cover = "";
    public String intro = "";
    /** Page the book was found on. */
    public String detailUrl = "";
    public String discoveredUrl = "";
    boolean pickedTitle, pickedCover;
    /** Page holding the chapter list (may equal detailUrl). */
    public String tocUrl = "";
    public boolean inShelf;
    public boolean pinned;
    public boolean finished;
    /** Zero means unrated or unfiled, respectively. */
    public int rating;
    public long folderId;
    /** No usable chapter list: chapters are discovered one by one through "next chapter" links. */
    public boolean linked;
    public long addedAt;
    public long lastReadAt;
    public int curIdx;
    public int curOffset;
    public int chapterCount;
    public int newCount;
    public String lastChapter = "";
    public long lastCheckAt;
    public long updatedAt;

    /** Imported from a file: there is no site to fetch anything from, the stored text is the book. */
    public boolean pdf() { return urlKey.startsWith("local:pdf:"); }

    public boolean local() {
        return urlKey.startsWith("local:");
    }
}
