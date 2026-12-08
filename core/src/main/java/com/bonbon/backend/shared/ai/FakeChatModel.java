package com.bonbon.backend.shared.ai;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** For tests and dev without Ollama: picks the first dish code it finds in the instructions and says so. */
class FakeChatModel implements ChatModel {

    private static final Pattern CODE = Pattern.compile("^(d\\d+) \\|", Pattern.MULTILINE);

    @Override
    public String answer(List<Message> messages, Map<String, Object> schema, int maxTokens) {
        var code = messages.stream().filter(m -> m.role() == Role.SYSTEM).map(m -> CODE.matcher(m.content()))
                .filter(java.util.regex.Matcher::find).map(m -> m.group(1)).findFirst();
        return code.map(c -> "{\"reply\":\"Bạn thử món này nhé (%s).\",\"dishIds\":[\"%s\"]}".formatted(c, c))
                .orElse("{\"reply\":\"Quanh đây chưa có món nào để gợi ý.\",\"dishIds\":[]}");
    }
}
