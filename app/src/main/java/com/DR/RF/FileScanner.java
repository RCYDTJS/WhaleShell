package com.DR.RF;

import android.os.Environment;
import android.util.Log;


import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import java.io.IOException;
import org.json.JSONException;
import java.io.Serializable;
import java.util.Iterator;
import android.os.Environment;
import android.util.Log;

public class FileScanner {

        private static final String STATE_FILE = "scan_state.json";
        private final File storageDir;
        private final File stateFile;

        public FileScanner(File appFilesDir) {
                this.storageDir = Environment.getExternalStorageDirectory();
                this.stateFile = new File(appFilesDir, STATE_FILE);
        }

        // 扫描当前文件系统，返回文件信息映射
        public Map<String, FileInfo> scan() {
                Map<String, FileInfo> map = new HashMap<>();
                scanRecursive(storageDir, map);
                return map;
        }

        private void scanRecursive(File file, Map<String, FileInfo> map) {
                if (file == null || !file.exists()) return;
                try {
                        if (file.isDirectory()) {
                                File[] children = file.listFiles();
                                if (children != null) {
                                        for (File child : children) {
                                                scanRecursive(child, map);
                                        }
                                }
                        } else {
                                map.put(file.getAbsolutePath(), new FileInfo(
                                                file.getAbsolutePath(),
                                                file.lastModified(),
                                                file.length()
                                        ));
                        }
                } catch (SecurityException e) {
                        // 跳过无法访问的目录（如 Android/data/ 部分子目录）
                        Log.w("FileScanner", "无法访问: " + file.getAbsolutePath());
                }
        }

        // 对比两次扫描结果，返回变化列表
        public List<ChangeEntry> compareMaps(Map<String, FileInfo> oldMap, Map<String, FileInfo> newMap) {
                List<ChangeEntry> changes = new ArrayList<>();
                if (oldMap == null) {
                        // 首次扫描，将所有文件标记为“新增”
                        for (Map.Entry<String, FileInfo> entry : newMap.entrySet()) {
                                changes.add(new ChangeEntry(entry.getKey(), "新增", entry.getValue()));
                        }
                        return changes;
                }

                // 检测新增和修改（仅记录新增）
                for (Map.Entry<String, FileInfo> entry : newMap.entrySet()) {
                        String path = entry.getKey();
                        if (!oldMap.containsKey(path)) {
                                changes.add(new ChangeEntry(path, "新增", entry.getValue()));
                        }
                }

                // 检测删除
                for (String path : oldMap.keySet()) {
                        if (!newMap.containsKey(path)) {
                                // 记录删除时，保留旧文件的信息
                                changes.add(new ChangeEntry(path, "删除", oldMap.get(path)));
                        }
                }

                return changes;
        }


        // 保存状态到文件
        public void saveState(Map<String, FileInfo> map) {
                try {
                        try (FileWriter writer = new FileWriter(stateFile)) {
                                JSONObject root = new JSONObject();
                                for (Map.Entry<String, FileInfo> entry : map.entrySet()) {
                                        FileInfo info = entry.getValue();
                                        JSONObject obj = new JSONObject();
                                        obj.put("path", info.path);
                                        obj.put("lastModified", info.lastModified);
                                        obj.put("size", info.size);
                                        obj.put("creationTime", info.creationTime);
                                        root.put(entry.getKey(), obj);
                                }
                                writer.write(root.toString());
                        }
                } catch (Exception e) {
                        e.printStackTrace();
                }
        }

        // 从文件加载状态
        public Map<String, FileInfo> loadState() {
                if (!stateFile.exists()) return null;
                try {
                        try (FileReader reader = new FileReader(stateFile)) {
                                StringBuilder sb = new StringBuilder();
                                char[] buffer = new char[1024];
                                int len;
                                while ((len = reader.read(buffer)) != -1) {
                                        sb.append(buffer, 0, len);
                                }
                                JSONObject root = new JSONObject(sb.toString());
                                Map<String, FileInfo> map = new HashMap<>();
                                Iterator<String> keys = root.keys();
                                while (keys.hasNext()) {
                                        String key = keys.next();
                                        JSONObject obj = root.getJSONObject(key);
                                        FileInfo info = new FileInfo(
                                                obj.getString("path"),
                                                obj.getLong("lastModified"),
                                                obj.getLong("size")
                                        );
                                        info.creationTime = obj.optLong("creationTime", System.currentTimeMillis());
                                        map.put(key, info);
                                }
                                return map;
                        }
                } catch (Exception e) {
                        e.printStackTrace();
                        return null;
                }
        }
}  // ← 这个 } 是 FileScanner 类的结束括号
