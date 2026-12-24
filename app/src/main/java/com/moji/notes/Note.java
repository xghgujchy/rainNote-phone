package com.moji.notes;

/** 笔记元数据（正文存放在 files/notes/<id>.md 或 .html，图片在 files/images/） */
public class Note {
    public String id;
    public String title;
    public String fileName;
    /** 页面格式：'md' 或 'html'（富文本） */
    public String format = "md";
    public String notebookId = "";
    public String sectionId = "";
    public long createdAt;
    public long updatedAt;
}
