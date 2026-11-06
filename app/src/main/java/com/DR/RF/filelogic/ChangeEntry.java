package com.DR.RF.filelogic;

public class ChangeEntry {
    public String path;
    public String type; // "新增" 或 "删除"
    public FileInfo info;

    public ChangeEntry(String path, String type, FileInfo info) {
        this.path = path;
        this.type = type;
        this.info = info;
    }
}


