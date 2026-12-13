package com.DR.RF.whale;

import com.DR.RF.page.DeepSeekClient;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/**
 * 子智能体：主智能体把一件相对独立的小任务（探索目录、整理资料、批量分析）交给它，
 * 它带着自己的上下文和同一套文件/命令工具跑完，只把结论交回来。
 *
 * 好处是主对话不会被大量中间输出淹没，也可以让主智能体“分头处理”多个小任务。
 * 子智能体不能再创建子智能体，且有时间上限，避免调用链和费用失控。
 */
final class SubAgent {

    /** 让 WhaleTools 执行工具（由主智能体传入，子智能体不会拿到 run_subagent 工具） */
    interface ToolHandler {
        String execute(String name, String arguments);
    }

    /** 交给主智能体的结论上限 */
    private static final int ANSWER_LIMIT = 6000;
    /** 单次工具结果放回子对话时的上限，避免上下文爆炸 */
    private static final int TOOL_RESULT_LIMIT = 3500;
    /** 整个子任务的墙钟上限 */
    private static final long TIME_BUDGET_MS = 180_000L;

    private SubAgent() {
    }

    /**
     * 同步跑一个子任务，必须在后台线程调用。
     *
     * @param rounds 最多允许多少轮“模型思考 + 工具调用”
     */
    static String run(String apiKey, String task, String focus, int rounds,
                      JSONArray tools, ToolHandler handler, String deviceBrief) {
        long deadline = System.currentTimeMillis() + TIME_BUDGET_MS;
        String system = systemPrompt(deviceBrief);
        DeepSeekClient client = new DeepSeekClient(apiKey, system);
        List<DeepSeekClient.Message> messages = new ArrayList<>();
        messages.add(DeepSeekClient.Message.system(system));
        messages.add(DeepSeekClient.Message.user(buildUserMessage(task, focus)));

        String answer = "";
        int roundUsed = 0;
        int toolUsed = 0;
        boolean timedOut = false;

        for (int round = 0; round < rounds; round++) {
            if (System.currentTimeMillis() > deadline) {
                timedOut = true;
                break;
            }
            DeepSeekClient.Reply reply;
            try {
                reply = client.complete(messages, tools, DeepSeekClient.MODEL);
            } catch (Exception e) {
                return "子智能体执行失败：" + friendlyError(e);
            }
            roundUsed = round + 1;
            if (!reply.hasToolCalls()) {
                answer = reply.content == null ? "" : reply.content.trim();
                break;
            }
            messages.add(DeepSeekClient.Message.assistantToolCalls(reply.content, reply.toolCalls));
            for (DeepSeekClient.ToolCall call : reply.toolCalls) {
                String result;
                try {
                    result = handler.execute(call.name, call.arguments);
                } catch (Exception e) {
                    result = "工具执行失败：" + e.getMessage();
                }
                toolUsed++;
                messages.add(DeepSeekClient.Message.tool(call.id, abbreviate(result, TOOL_RESULT_LIMIT)));
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("子智能体已完成（").append(roundUsed).append(" 轮，")
                .append(toolUsed).append(" 次工具调用");
        if (timedOut) {
            sb.append("，到达 ").append(TIME_BUDGET_MS / 1000).append(" 秒时间上限");
        }
        sb.append("）：\n\n");
        if (answer.isEmpty()) {
            sb.append("子智能体在轮数上限内没有给出结论。");
            sb.append("可以给它更具体的任务（写清路径和期望输出），或自己接着做。");
        } else {
            sb.append(answer);
        }
        return abbreviate(sb.toString(), ANSWER_LIMIT);
    }

    private static String buildUserMessage(String task, String focus) {
        StringBuilder sb = new StringBuilder(task.trim());
        if (focus != null && !focus.trim().isEmpty()) {
            sb.append("\n\n希望重点给出：").append(focus.trim());
        }
        return sb.toString();
    }

    private static String systemPrompt(String deviceBrief) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是 WhaleShell 手机助手的子智能体。主智能体把一个独立的小任务交给你，")
                .append("你看不到用户与主智能体的对话，只能依据任务描述工作。\n");
        if (deviceBrief != null && !deviceBrief.trim().isEmpty()) {
            sb.append(deviceBrief.trim()).append('\n');
        }
        sb.append("工作规则：\n")
                .append("1. 不要向用户提问，也不要要求用户确认；信息不足时按最合理的假设先做，并在结论里写明假设。\n")
                .append("2. 需要看文件或执行命令时直接调用工具；一律使用绝对路径，不要依赖当前目录。\n")
                .append("3. 只做任务范围内的事；不要删除或覆盖用户的重要文件，不碰系统关键目录。\n")
                .append("4. 最后用中文给出结论：先用一句话说明结果，再列关键发现、路径、数据；")
                .append("不要贴大段原始命令输出，也不要编造没有执行过的命令结果。");
        return sb.toString();
    }

    private static String friendlyError(Exception e) {
        if (e instanceof DeepSeekClient.ApiException) {
            int status = ((DeepSeekClient.ApiException) e).statusCode;
            if (status == 401) {
                return "API Key 无效或已过期（401）。";
            }
            if (status == 402) {
                return "DeepSeek 账户余额不足（402）。";
            }
            if (status == 429) {
                return "请求太频繁（429），请稍后再试。";
            }
            return "请求失败（HTTP " + status + "）：" + e.getMessage();
        }
        String message = e.getMessage();
        return message == null || message.trim().isEmpty() ? e.toString() : message;
    }

    private static String abbreviate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars)
                + "\n…（内容过长，已截断 " + (text.length() - maxChars) + " 字符）";
    }
}
