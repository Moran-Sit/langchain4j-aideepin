package com.moyz.adi.common.helper;

import com.hankcs.hanlp.HanLP;
import com.moyz.adi.common.languagemodel.AbstractLLMService;
import com.moyz.adi.common.vo.ChatModelBuilderProperties;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.moyz.adi.common.cosntant.AdiConstant.*;
import static com.moyz.adi.common.cosntant.AdiConstant.ModelPlatform.SILICONFLOW;

/**
 * @author Wolf
 * @description TextHelper
 * @date 2025/12/19 23:53
 */
@Component
@Slf4j
public class TextHelper {

    private static final String DEFAULT_SENTENCE_SEPARATOR = "[。？?！!；;]";

    private static final Pattern SENTENCE_PATTERN = Pattern.compile("(?<=[。？?！!；;])");

    private static EmbeddingModel MODEL;

    public TextHelper(EmbeddingModel embeddingModel) {
        MODEL = embeddingModel;
    }

    public static String generateBrief(String text) {
        String brief = HanLP.getSummary(text, (int) (text.length() * 0.3), DEFAULT_SENTENCE_SEPARATOR);
        log.info("摘要：{}", brief);
        return brief.trim();
    }

    public static String generateBriefByLLM(String text) {
        AbstractLLMService llmService = LLMContext.getServiceOrDefault(SILICONFLOW, SILICONFLOW_DEFAULT_FREE_MODEL);
        ChatModel chatModel = llmService.buildChatLLM(
                ChatModelBuilderProperties.builder()
                        .temperature(LLM_TEMPERATURE_DEFAULT)
                        .build());
        ChatResponse aiMessageResponse = chatModel.chat(UserMessage.from(BRIEF_PROMPT_TEMPLATE.replace("{{content}}", text).replace("{{length}}",String.valueOf(text.length()))));
        String brief = aiMessageResponse.aiMessage().text();
        log.info("摘要：{}", brief);
        return brief.trim();
    }

    public static String generateBrief(String text, Integer topK) {
        // 1️⃣ 全文 embedding
        Embedding documentEmbedding = MODEL.embed(text).content();

        // 2️⃣ 分句
        List<String> sentences = Arrays.stream(SENTENCE_PATTERN.split(text))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        // 3️⃣ 句子 embedding（逐句即可，简单直观）
        Map<String, Double> scores = new LinkedHashMap<>();
        for (String sentence : sentences) {
            Embedding sentenceEmbedding = MODEL.embed(sentence).content();
            double similarity = cosine(
                    sentenceEmbedding.vector(),
                    documentEmbedding.vector()
            );
            scores.put(sentence, similarity);
        }

        // 4️⃣ 取 Top-K 作为摘要
        String topKSentences = scores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(topK != null ? topK : 5)
                .map(Map.Entry::getKey).collect(Collectors.joining(";"));
        log.info("topK：{}", topKSentences);
        return generateBrief(topKSentences);
    }

    // 余弦相似度
    public static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

}
