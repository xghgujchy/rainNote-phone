package com.moji.notes;

/** 笔记元数据（正文存放在 files/notes/<id>.md） */
public class Note {
    public String id;
    public String title;
    public String fileName;
    public long createdAt;
    public long updatedAt;
}
