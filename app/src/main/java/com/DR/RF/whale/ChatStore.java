package com.DR.RF.whale;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Whale 对话持久化：SQLite 保存会话与消息，超过 30 天的会话自动清理。
 *
 * v2 起除了用户消息和最终回答，还会保存 assistant 的 tool_calls 与 tool 结果，
 * 这样用户回复“继续”时 AI 能看到上次已经做过哪些操作，不会重复踩坑。
 */
public final class ChatStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "whale_chats.db";
    private static final int DB_VERSION = 2;

    public static final long RETENTION_MS = 30L * 24 * 60 * 60 * 1000;

    public static final class Conversation {
        public long id;
        public String title;
        public long createdAt;
        public long updatedAt;
        public int messageCount;
    }

    public static final class StoredMessage {
        public String role;
        public String content;
        /** JSON：assistant 的 tool_calls，或 tool 消息的 {"tool_call_id":...} */
        public String payload;

        StoredMessage(String role, String content, String payload) {
            this.role = role;
            this.content = content;
            this.payload = payload;
        }
    }

    public ChatStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE conversations ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "conversation_id INTEGER NOT NULL,"
                + "role TEXT NOT NULL,"
                + "content TEXT NOT NULL,"
                + "payload TEXT,"
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_messages_conversation ON messages(conversation_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE messages ADD COLUMN payload TEXT");
            } catch (Exception ignored) {
            }
        }
    }

    public long createConversation(String title) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("title", title == null || title.trim().isEmpty() ? "新对话" : title.trim());
        values.put("created_at", now);
        values.put("updated_at", now);
        return getWritableDatabase().insert("conversations", null, values);
    }

    public void appendMessage(long conversationId, String role, String content) {
        appendMessage(conversationId, role, content, null);
    }

    public void appendMessage(long conversationId, String role, String content, String payload) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("conversation_id", conversationId);
        values.put("role", role);
        values.put("content", content == null ? "" : content);
        values.put("payload", payload);
        values.put("created_at", now);
        getWritableDatabase().insert("messages", null, values);
        touch(conversationId);
    }

    public void updateTitle(long conversationId, String title) {
        ContentValues values = new ContentValues();
        values.put("title", title);
        getWritableDatabase().update("conversations", values, "id=?",
                new String[]{String.valueOf(conversationId)});
    }

    public void touch(long conversationId) {
        ContentValues values = new ContentValues();
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("conversations", values, "id=?",
                new String[]{String.valueOf(conversationId)});
    }

    public List<Conversation> listConversations() {
        List<Conversation> result = new ArrayList<>();
        Cursor cursor = null;
        try {
            cursor = getReadableDatabase().rawQuery(
                    "SELECT c.id, c.title, c.created_at, c.updated_at,"
                            + " (SELECT COUNT(*) FROM messages m WHERE m.conversation_id=c.id) AS cnt"
                            + " FROM conversations c ORDER BY c.updated_at DESC", null);
            while (cursor.moveToNext()) {
                Conversation item = new Conversation();
                item.id = cursor.getLong(0);
                item.title = cursor.getString(1);
                item.createdAt = cursor.getLong(2);
                item.updatedAt = cursor.getLong(3);
                item.messageCount = cursor.getInt(4);
                result.add(item);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return result;
    }

    public Conversation latestConversation() {
        List<Conversation> all = listConversations();
        return all.isEmpty() ? null : all.get(0);
    }

    public List<StoredMessage> loadMessages(long conversationId) {
        List<StoredMessage> result = new ArrayList<>();
        Cursor cursor = null;
        try {
            cursor = getReadableDatabase().query("messages",
                    new String[]{"role", "content", "payload"}, "conversation_id=?",
                    new String[]{String.valueOf(conversationId)}, null, null, "id ASC");
            while (cursor.moveToNext()) {
                String payload = cursor.isNull(2) ? null : cursor.getString(2);
                result.add(new StoredMessage(cursor.getString(0), cursor.getString(1), payload));
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return result;
    }

    public void deleteConversation(long conversationId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("messages", "conversation_id=?", new String[]{String.valueOf(conversationId)});
        db.delete("conversations", "id=?", new String[]{String.valueOf(conversationId)});
    }

    /** 清理超过保留期限（默认 30 天）的会话，返回删除数量 */
    public int purgeOlderThan(long cutoffMillis) {
        SQLiteDatabase db = getWritableDatabase();
        List<Long> ids = new ArrayList<>();
        Cursor cursor = null;
        try {
            cursor = db.rawQuery("SELECT id FROM conversations WHERE updated_at < ?",
                    new String[]{String.valueOf(cutoffMillis)});
            while (cursor.moveToNext()) {
                ids.add(cursor.getLong(0));
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        for (Long id : ids) {
            db.delete("messages", "conversation_id=?", new String[]{String.valueOf(id)});
            db.delete("conversations", "id=?", new String[]{String.valueOf(id)});
        }
        return ids.size();
    }
}
