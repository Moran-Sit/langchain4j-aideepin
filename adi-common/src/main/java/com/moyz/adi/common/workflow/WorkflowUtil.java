package com.moyz.adi.common.workflow;

import com.moyz.adi.common.entity.AiModel;
import com.moyz.adi.common.entity.User;
import com.moyz.adi.common.entity.UserMcp;
import com.moyz.adi.common.entity.WorkflowNode;
import com.moyz.adi.common.enums.WfIODataTypeEnum;
import com.moyz.adi.common.helper.LLMContext;
import com.moyz.adi.common.languagemodel.AbstractLLMService;
import com.moyz.adi.common.service.UserMcpService;
import com.moyz.adi.common.util.LLMTokenUtil;
import com.moyz.adi.common.util.SpringUtil;
import com.moyz.adi.common.util.UuidUtil;
import com.moyz.adi.common.vo.ChatModelBuilderProperties;
import com.moyz.adi.common.vo.ChatModelRequestParams;
import com.moyz.adi.common.vo.SseAskParams;
import com.moyz.adi.common.workflow.data.NodeIOData;
import com.moyz.adi.common.workflow.data.NodeIODataContent;
import com.moyz.adi.common.workflow.node.humanfeedback.HumanFeedbackNode;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.*;
import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.DefaultChatRequestParameters;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolService;
import dev.langchain4j.service.tool.ToolServiceContext;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.bsc.langgraph4j.langchain4j.generators.StreamingChatGenerator;
import org.bsc.langgraph4j.state.AgentState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static com.moyz.adi.common.cosntant.AdiConstant.ConversationConstant.ANSWER_CONTENT_TYPE_TEXT;
import static com.moyz.adi.common.cosntant.AdiConstant.RESPONSE_FORMAT_TYPE_JSON_OBJECT;
import static com.moyz.adi.common.cosntant.AdiConstant.WorkflowConstant.DEFAULT_OUTPUT_PARAM_NAME;

@Slf4j
public class WorkflowUtil {

    public static String renderTemplate(String template, List<NodeIOData> values) {
        String result = template;
        for (NodeIOData next : values) {
            String name = next.getName();
            NodeIODataContent<?> dataContent = next.getContent();
            if (dataContent.getType().equals(WfIODataTypeEnum.FILES.getValue())) {
                List<String> value = (List) dataContent.getValue();
                result = result.replace("{" + name + "}", String.join(",", value));
            } else if (dataContent.getType().equals(WfIODataTypeEnum.OPTIONS.getValue())) {
                Map<String, Object> value = (Map<String, Object>) dataContent.getValue();
                result = result.replace("{" + name + "}", value.toString());
            } else {
                result = result.replace("{" + name + "}", dataContent.getValue().toString());
            }
        }
        return result;
    }

    // StreamingChatGenerator中onCompleteResponse调用的mapResult.apply返回则该WorkflowNode标记完成，不适用LLM-工具-LLM场景
    public static void streamingInvokeLLM(WfState wfState, WfNodeState state, WorkflowNode node, String modelPlatform, String modelName, List<ChatMessage> chatMessages) {
        log.info("stream invoke");
        AbstractLLMService llmService = LLMContext.getServiceOrDefault(modelPlatform, modelName);
        StreamingChatGenerator<AgentState> streamingGenerator = StreamingChatGenerator.builder()
                .mapResult(response -> {
                    AiMessage responseAiMessage = response.aiMessage();
                    AtomicReference<String> responseRef = new AtomicReference<>(responseAiMessage.text());
                    TokenUsage tokenUsage = response.metadata().tokenUsage();
//                    if (responseAiMessage.hasToolExecutionRequests()) {
//                        Map<ToolSpecification, McpClient> toolSpecificationMcpClientMap = llmService.getRequestTools(createMcpClients(wfState.getUser().getId()));
//                        // 如果有工具执行请求
//                        List<ToolExecutionResultMessage> toolExecutionMessages = llmService.createToolExecutionMessages(responseAiMessage, toolSpecificationMcpClientMap);
//                        //mcp调用消息格式参考：https://docs.langchain4j.dev/tutorials/tools/
//                        SseAskParams sseAskParams = new SseAskParams();
//                        sseAskParams.setUuid(wfState.getUuid());
//                        sseAskParams.setAnswerContentType(ANSWER_CONTENT_TYPE_TEXT);
//                        sseAskParams.setModelProperties(ChatModelBuilderProperties.builder().build());
//                        sseAskParams.setHttpRequestParams(ChatModelRequestParams.builder()
//                                .systemMessage("""
//                                        你已完成相关的工具调用。
//
//                                        以下是工具返回的结果：
//                                         {tool_results}
//
//                                        请根据工具返回结果判断：
//                                        - 任务是否已经完成
//
//                                        规则：
//                                        - 如果任务已完成，对信息进行归纳总结，否则根据用户输入继续思考下一步行动
//                                        """.replace("{tool_results}", toolExecutionMessages.stream().map(msg -> "- " + msg.toolName() + ": " + msg.text()).collect(Collectors.joining("\n"))))
//                                .userMessage(((UserMessage) chatMessages.get(chatMessages.size() - 1)).contents().stream().map(text -> {
//                                    if(text instanceof TextContent textContent){
//                                        return textContent.text();
//                                    }
//                                    throw new RuntimeException("unknown content type:" + text.getClass());
//                                }).collect(Collectors.joining())).mcpClients(createMcpClients(wfState.getUser().getId())).build());
//                        sseAskParams.setModelName(modelName);
//
//                        sseAskParams.setUser(wfState.getUser());
//                        llmService.streamingChat(sseAskParams, (llmResponse, promptMeta, answerMeta) -> {
//                            responseRef.set(llmResponse.getContent());
//                            tokenUsage.add(new TokenUsage(promptMeta.getTokens(), answerMeta.getTokens(), promptMeta.getTokens() + answerMeta.getTokens()));
//                        });
//                        return Map.of("completeResult", null);
//                    }else {
                        String responseTxt = responseRef.get();
                        log.info("llm response:{}", response);
                        LLMTokenUtil.cacheTokenUsage(llmService.getStringRedisTemplate(), wfState.getUuid(), tokenUsage);
                        NodeIOData output = NodeIOData.createByText(DEFAULT_OUTPUT_PARAM_NAME, "", responseTxt);
                        wfState.getNodeStateByNodeUuid(node.getUuid()).ifPresent(item -> item.getOutputs().add(output));
                        return Map.of("completeResult", responseTxt);
//                    }
                })
                .startingNode(node.getUuid())
                .startingState(state)
                .build();
        StreamingChatModel streamingLLM = llmService.buildStreamingChatModel(
                ChatModelBuilderProperties
                        .builder()
                        .build()
        );
        streamingLLM.chat(createChatRequest(llmService.getAiModel(), buildChatRequestParams(wfState.getUser()), chatMessages), streamingGenerator.handler());
        wfState.getNodeToStreamingGenerator().put(node.getUuid(), streamingGenerator);
        //LLM返回的chunk存放在阻塞队列中，此处不做处理，交由WorkflowEngine统一处理
//            for (StreamingOutput<AgentState> r : streamingGenerator) {
//                log.info("chunk:{}", r);
//            }
//            Optional<Object> resultValue = streamingGenerator.resultValue();
//            if (resultValue.isPresent()) {
//                Map<String, String> resultMap = (Map<String, String>) resultValue.get();
//                WfNodeIODataText output = new WfNodeIODataText(DEFAULT_OUTPUT_PARAM_NAME, resultMap.get("completeResult"));
//                return List.of(output);
//            }
    }

    public static NodeIOData invokeLLM(WfState wfState, String modelPlatform, String modelName, String prompt) {
        log.info("common invoke");
        AbstractLLMService llmService = LLMContext.getServiceOrDefault(modelPlatform, modelName);
        SseAskParams sseAskParams = new SseAskParams();
        sseAskParams.setUuid(wfState.getUuid());
        sseAskParams.setHttpRequestParams(ChatModelRequestParams.builder().systemMessage(StringUtils.EMPTY).userMessage(prompt).mcpClients(createMcpClients(wfState.getUser().getId())).build());
        sseAskParams.setModelName(llmService.getAiModel().getName());
        sseAskParams.setUser(wfState.getUser());
        ChatResponse response = llmService.chat(sseAskParams);
        log.info("llm response:{}", response);
        return NodeIOData.createByText(DEFAULT_OUTPUT_PARAM_NAME, "", response.aiMessage().text());
    }

    private static ChatModelRequestParams buildChatRequestParams(User user) {
        ChatModelRequestParams.ChatModelRequestParamsBuilder builder = ChatModelRequestParams.builder();
        builder.mcpClients(createMcpClients(user.getId()));
        return builder.build();
    }

    private static List<McpClient> createMcpClients(Long userId) {
        UserMcpService userMcpService = SpringUtil.getBean(UserMcpService.class);
        List<UserMcp> userMcps = userMcpService.searchEnableByUserId(userId);
        try {
            return userMcpService.createMcpClients(userId, userMcps.stream().map(UserMcp::getMcpId).toList());
        } catch (Exception e) {
            // 若创建McpClient异常则跳过，不影响LLM调用
            log.error("create mcp clients error", e);
            return Collections.emptyList();
        }
    }

    private static ChatRequest createChatRequest(AiModel aiModel, ChatModelRequestParams httpRequestParams, List<ChatMessage> chatMessages) {

        DefaultChatRequestParameters.Builder<?> builder = ChatRequestParameters.builder();
        // Mcp
        List<ToolSpecification> toolSpecifications;
        List<McpClient> mcpClients = httpRequestParams.getMcpClients();
        if (!CollectionUtils.isEmpty(mcpClients)) {
//            log.info("no mcp clients configured, skip tool spec creation");
            ToolProvider toolProvider = McpToolProvider.builder()
                    .mcpClients(mcpClients)
                    .build();
            ToolService toolService = new ToolService();
            toolService.toolProvider(toolProvider);
            ToolServiceContext toolServiceContext = toolService.createContext(UuidUtil.createShort(), ((UserMessage) chatMessages.get(chatMessages.size() - 1)));
            log.info("tool specs:{}", toolServiceContext.toolSpecifications());
            toolSpecifications = toolServiceContext.toolSpecifications();
            builder.toolSpecifications(toolSpecifications);
        }
        // Response format
        String responseFormat = httpRequestParams.getResponseFormat();
        log.info("Response format:{}", responseFormat);
        if (StringUtils.isNotBlank(responseFormat)) {
            if (aiModel.getResponseFormatTypes().contains(responseFormat)) {
                builder.responseFormat(RESPONSE_FORMAT_TYPE_JSON_OBJECT.equals(responseFormat) ? ResponseFormat.JSON : ResponseFormat.TEXT);
            } else {
                log.warn("当前模型不支持返回json格式（常用的LLM基本都支持返回json格式，请检查对应的模型表 ai_model.response_format_types 是否包含了 json_object），模型名称：{}, 当前支持的格式：{}", aiModel.getName(), aiModel.getResponseFormatTypes());
            }
        }
        return ChatRequest.builder()
                .messages(chatMessages)
                .parameters(builder.build())
                .build();
    }

    public static String getHumanFeedbackTip(String nodeUuid, List<WorkflowNode> wfNodes) {
        WorkflowNode wfNode = wfNodes.stream().filter(item -> item.getUuid().equals(nodeUuid)).findFirst().orElse(null);
        if (null == wfNode) {
            return "";
        }
        return HumanFeedbackNode.getTip(wfNode);
    }
}
