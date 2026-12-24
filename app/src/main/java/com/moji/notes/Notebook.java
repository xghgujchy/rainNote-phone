package com.moji.notes;

import java.util.ArrayList;
import java.util.List;

/** 笔记本（含分区） */
public class Notebook {
    public String id;
    public String name;
    public long createdAt;
    public final List<Section> sections = new ArrayList<Section>();

    /** 分区 */
    public static class Section {
        public String id;
        public String name;
        public long createdAt;
    }
}
