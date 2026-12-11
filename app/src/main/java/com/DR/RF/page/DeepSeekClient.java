package com.DR.RF.page;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * DeepSeek Chat API 封装（支持 Tool Calls / 函数调用）。
 *
 * 两种用法：
 *  - {@link #complete(List, JSONArray)}：同步调用，适合在后台线程里跑 Agent 循环；
 *  - {@link #sendMessage(String, Callback)}：旧的单轮异步用法，保留兼容。
 */
public class DeepSeekClient {

    public static final String MODEL = "deepseek-chat";

    /** 支持图片输入的模型（deepseek-flash 支持图文混合，旧名 deepseek-v4-flash-vision-exp 也可用） */
    public static final String MODEL_VISION = "deepseek-flash";

    private static final String API_URL = "https://api.deepseek.com/chat/completions";

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json;charset=UTF-8");

    private static final String DEFAULT_SYSTEM_PROMPT =
            "你是一个全能的助手，需要写代码或执行命令时，你严谨准确；需要创意时，你想象力丰富。";

    /** 模型请求调用的一次工具 */
    public static final class ToolCall {
        public final String id;
        public final String name;
        public final String arguments;

        public ToolCall(String id, String name, String arguments) {
            this.id = id;
            this.name = name;
            this.arguments = arguments;
        }
    }

    /** 一条对话消息（system / user / assistant / tool） */
    public static final class Message {
        public final String role;
        public String content;
        public String toolCallId;
        public List<ToolCall> toolCalls;
        /** 已经编码好的图片 data URL（data:image/...;base64,...） */
        public final List<String> imageDataUrls = new ArrayList<>();
        /** 本地图片路径：历史消息恢复时按需重新编码，不重复存在数据库里 */
        public String imagePath;

        public Message(String role, String content) {
            this.role = role;
            this.content = content;
        }

        public boolean hasImages() {
            return !imageDataUrls.isEmpty();
        }

        public static Message system(String content) {
            return new Message("system", content);
        }

        public static Message user(String content) {
            return new Message("user", content);
        }

        public static Message assistant(String content) {
            return new Message("assistant", content);
        }

        public static Message assistantToolCalls(String content, List<ToolCall> calls) {
            Message message = new Message("assistant", content);
            message.toolCalls = calls;
            return message;
        }

        public static Message tool(String toolCallId, String content) {
            Message message = new Message("tool", content);
            message.toolCallId = toolCallId;
            return message;
        }
    }

    /** 一次模型回复 */
    public static final class Reply {
        public final String content;
        public final List<ToolCall> toolCalls;
        public final String finishReason;

        public Reply(String content, List<ToolCall> toolCalls, String finishReason) {
            this.content = content;
            this.toolCalls = toolCalls == null ? new ArrayList<ToolCall>() : toolCalls;
            this.finishReason = finishReason;
        }

        public boolean hasToolCalls() {
            return !toolCalls.isEmpty();
        }
    }

    /** HTTP 非 2xx 时抛出，便于上层区分“不支持 tools”“Key 无效”等情况 */
    public static class ApiException extends IOException {
        public final int statusCode;
        public final String responseBody;

        public ApiException(int statusCode, String responseBody) {
            super("HTTP " + statusCode + (responseBody == null || responseBody.isEmpty()
                    ? "" : "：" + abbreviate(responseBody)));
            this.statusCode = statusCode;
            this.responseBody = responseBody;
        }

        private static String abbreviate(String value) {
            String trimmed = value.trim();
            return trimmed.length() > 500 ? trimmed.substring(0, 500) + "…" : trimmed;
        }
    }

    public interface Callback {
        void onSuccess(String reply);

        void onError(String error);
    }

    private final OkHttpClient httpClient;
    private final String apiKey;
    private final String systemPrompt;

    public DeepSeekClient(String apiKey) {
        this(apiKey, DEFAULT_SYSTEM_PROMPT);
    }

    public DeepSeekClient(String apiKey, String systemPrompt) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.systemPrompt = (systemPrompt == null || systemPrompt.trim().isEmpty())
                ? DEFAULT_SYSTEM_PROMPT : systemPrompt.trim();
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .readTimeout(180, TimeUnit.SECONDS)
                .callTimeout(240, TimeUnit.SECONDS)
                .build();
    }

    /**
     * 同步请求。必须在后台线程调用。
     *
     * @param messages 完整对话（包含 system）
     * @param tools    工具定义；null/空表示普通聊天
     */
    public Reply complete(List<Message> messages, JSONArray tools) throws IOException {
        return complete(messages, tools, MODEL);
    }

    /**
     * 同步请求。必须在后台线程调用。
     *
     * @param messages 完整对话（包含 system）
     * @param tools    工具定义；null/空表示普通聊天
     * @param model    模型名；带图片时用 {@link #MODEL_VISION}
     */
    public Reply complete(List<Message> messages, JSONArray tools, String model) throws IOException {
        if (apiKey.isEmpty()) {
            throw new IOException("API Key 为空");
        }
        JSONObject requestBodyJson = buildRequestBody(messages, tools, model);

        RequestBody body = RequestBody.create(requestBodyJson.toString(), JSON_MEDIA);
        Request request = new Request.Builder()
                .url(API_URL)
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            ResponseBody responseBody = response.body();
            String raw = responseBody == null ? "" : responseBody.string();
            if (!response.isSuccessful()) {
                throw new ApiException(response.code(), raw);
            }
            return parseReply(raw);
        }
    }

    /** 构建请求体（拆出来方便单元测试 / 调试） */
    static JSONObject buildRequestBody(List<Message> messages, JSONArray tools, String model)
            throws IOException {
        JSONObject requestBodyJson = new JSONObject();
        try {
            requestBodyJson.put("model",
                    model == null || model.trim().isEmpty() ? MODEL : model);
            requestBodyJson.put("messages", toJson(messages));
            requestBodyJson.put("temperature", 0.7);
            requestBodyJson.put("max_tokens", 4096);
            requestBodyJson.put("stream", false);
            if (tools != null && tools.length() > 0) {
                requestBodyJson.put("tools", tools);
                requestBodyJson.put("tool_choice", "auto");
            }
        } catch (JSONException e) {
            throw new IOException("构建请求失败：" + e.getMessage());
        }
        return requestBodyJson;
    }

    private Reply parseReply(String raw) throws IOException {
        try {
            JSONObject json = new JSONObject(raw);
            JSONArray choices = json.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new IOException("响应中不包含 choices");
            }
            JSONObject firstChoice = choices.getJSONObject(0);
            JSONObject messageObj = firstChoice.optJSONObject("message");
            if (messageObj == null) {
                throw new IOException("响应中不包含 message");
            }
            String content = messageObj.isNull("content") ? "" : messageObj.optString("content", "");
            List<ToolCall> calls = new ArrayList<>();
            JSONArray toolCalls = messageObj.optJSONArray("tool_calls");
            if (toolCalls != null) {
                for (int i = 0; i < toolCalls.length(); i++) {
                    JSONObject call = toolCalls.getJSONObject(i);
                    JSONObject function = call.optJSONObject("function");
                    if (function == null) {
                        continue;
                    }
                    calls.add(new ToolCall(
                            call.optString("id", "call_" + i),
                            function.optString("name", ""),
                            function.optString("arguments", "{}")));
                }
            }
            String finishReason = firstChoice.optString("finish_reason", "");
            return new Reply(content, calls, finishReason);
        } catch (JSONException e) {
            throw new IOException("解析响应失败：" + e.getMessage());
        }
    }

    private static JSONArray toJson(List<Message> messages) throws JSONException {
        JSONArray array = new JSONArray();
        for (Message message : messages) {
            JSONObject item = new JSONObject();
            item.put("role", message.role);
            if ("tool".equals(message.role)) {
                item.put("tool_call_id", message.toolCallId == null ? "" : message.toolCallId);
                item.put("content", message.content == null ? "" : message.content);
            } else if (message.toolCalls != null && !message.toolCalls.isEmpty()) {
                item.put("content", message.content == null ? "" : message.content);
                JSONArray calls = new JSONArray();
                for (ToolCall call : message.toolCalls) {
                    JSONObject callJson = new JSONObject();
                    callJson.put("id", call.id);
                    callJson.put("type", "function");
                    JSONObject function = new JSONObject();
                    function.put("name", call.name);
                    function.put("arguments", call.arguments == null ? "{}" : call.arguments);
                    callJson.put("function", function);
                    calls.put(callJson);
                }
                item.put("tool_calls", calls);
            } else if (message.hasImages()) {
                // 图文混合：content 变成 block 数组（OpenAI / DeepSeek 兼容格式）
                JSONArray contentArray = new JSONArray();
                String text = message.content == null ? "" : message.content;
                if (!text.isEmpty()) {
                    JSONObject textBlock = new JSONObject();
                    textBlock.put("type", "text");
                    textBlock.put("text", text);
                    contentArray.put(textBlock);
                }
                for (String dataUrl : message.imageDataUrls) {
                    JSONObject imageBlock = new JSONObject();
                    imageBlock.put("type", "image_url");
                    JSONObject imageUrl = new JSONObject();
                    imageUrl.put("url", dataUrl);
                    imageUrl.put("detail", "auto");
                    imageBlock.put("image_url", imageUrl);
                    contentArray.put(imageBlock);
                }
                item.put("content", contentArray);
            } else {
                item.put("content", message.content == null ? "" : message.content);
            }
            array.put(item);
        }
        return array;
    }

    /** 旧的单轮异步接口（保留兼容，内部转成同步请求 + 后台线程） */
    public void sendMessage(final String userMessage, final Callback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<Message> messages = new ArrayList<>();
                    messages.add(Message.system(systemPrompt));
                    messages.add(Message.user(userMessage));
                    Reply reply = complete(messages, null);
                    if (callback != null) {
                        callback.onSuccess(reply.content);
                    }
                } catch (Exception e) {
                    if (callback != null) {
                        callback.onError("请求失败：" + e.getMessage());
                    }
                }
            }
        }, "deepseek-request").start();
    }
}
