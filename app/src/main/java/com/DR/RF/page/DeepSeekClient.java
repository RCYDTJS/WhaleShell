package com.DR.RF.page;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * DeepSeek Chat API 的简单 Java 封装。
 * 用法：new DeepSeekClient(apiKey).sendMessage("你好", callback);
 */
public class DeepSeekClient {

    private static final String API_URL = "https://api.deepseek.com/chat/completions";

    // 请求体固定为 JSON
    private static final MediaType JSON_MEDIA = MediaType.parse("application/json;charset=UTF-8");

    private static final String DEFAULT_SYSTEM_PROMPT =
            "你是一个全能的助手，需要写代码或执行命令时，你严谨准确；需要创意时，你想象力丰富。";

    // 回调接口：成功返回 AI 回复，失败返回错误信息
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
        this.apiKey = apiKey;
        this.systemPrompt = (systemPrompt == null || systemPrompt.trim().isEmpty())
                ? DEFAULT_SYSTEM_PROMPT : systemPrompt.trim();
        // 复用 OkHttpClient，设置连接超时与读取超时
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    public void sendMessage(String userMessage, final Callback callback) {
        try {
            JSONArray messages = new JSONArray();

            JSONObject systemMsg = new JSONObject();
            systemMsg.put("role", "system");
            systemMsg.put("content", systemPrompt);
            messages.put(systemMsg);

            JSONObject userMsg = new JSONObject();
            userMsg.put("role", "user");
            userMsg.put("content", userMessage);
            messages.put(userMsg);

            JSONObject requestBodyJson = new JSONObject();
            requestBodyJson.put("model", "deepseek-chat");
            requestBodyJson.put("messages", messages);
            requestBodyJson.put("temperature", 0.7); // 0~2，越低越严谨，越高越有创意
            requestBodyJson.put("max_tokens", 4096); // 限制回复长度
            requestBodyJson.put("stream", false);

            RequestBody body = RequestBody.create(requestBodyJson.toString(), JSON_MEDIA);
            Request request = new Request.Builder()
                    .url(API_URL)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Content-Type", "application/json")
                    .post(body)
                    .build();

            httpClient.newCall(request).enqueue(new okhttp3.Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    callback.onError("网络请求失败：" + e.getMessage());
                }

                @Override
                public void onResponse(Call call, Response response) {
                    try (ResponseBody responseBody = response.body()) {
                        if (!response.isSuccessful()) {
                            callback.onError("服务器返回错误，HTTP 状态码：" + response.code());
                            return;
                        }
                        if (responseBody == null) {
                            callback.onError("响应体为空");
                            return;
                        }
                        String rawJson = responseBody.string();
                        JSONObject json = new JSONObject(rawJson);
                        JSONArray choices = json.getJSONArray("choices");
                        if (choices.length() == 0) {
                            callback.onError("响应中不包含 choices");
                            return;
                        }
                        JSONObject firstChoice = choices.getJSONObject(0);
                        JSONObject messageObj = firstChoice.getJSONObject("message");
                        String reply = messageObj.getString("content");
                        callback.onSuccess(reply);
                    } catch (Exception e) {
                        callback.onError("解析响应失败：" + e.getMessage());
                    }
                }
            });

        } catch (Exception e) {
            callback.onError("构建请求失败：" + e.getMessage());
        }
    }
}
