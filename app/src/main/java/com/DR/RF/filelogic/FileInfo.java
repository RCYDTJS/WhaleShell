package com.DR.RF.filelogic;

import java.io.Serializable;

public class FileInfo implements Serializable {
        public String path;
        public long lastModified;
        public long size;
        public long creationTime; // 首次发现时间（不是系统创建时间）

        public FileInfo(String path, long lastModified, long size) {
                this.path = path;
                this.lastModified = lastModified;
                this.size = size;
                this.creationTime = System.currentTimeMillis();
        }
}

