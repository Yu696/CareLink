package org.carelink.yu.ai;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import org.carelink.common.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Only the final content leaves this adapter. Never log prompts, credentials or model payloads. */
@Component
public class DeepSeekClient {
    public record Message(String role,String content) {}
    private final RestClient http;
    private final ObjectMapper json;
    private final String key;
    private final String model;

    public DeepSeekClient(ObjectMapper json, @Value("${DEEPSEEK_API_KEY:}") String key,
                          @Value("${DEEPSEEK_MODEL:deepseek-flash}") String model, @Value("${carelink.ai.base-url:https://api.deepseek.com}") String endpoint) {
        this.json=json;
        this.key=key;
        this.model=model;
        var factory=new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(60000);
        http=RestClient.builder().requestFactory(factory).baseUrl(endpoint).build();
    }
    public String model() { return model; }

    private RestClient.RequestBodySpec request(String system,List<Message> history,boolean stream) {
        if (key.isBlank()) throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        var messages=new ArrayList<Message>();
        messages.add(new Message("system",system));
        messages.addAll(history);
        var body=new LinkedHashMap<String,Object>();
        body.put("model",model);
        body.put("messages",messages);
        body.put("thinking",Map.of("type","enabled"));
        body.put("reasoning_effort","high");
        body.put("stream",stream);
        body.put("max_tokens",8192);
        if (!stream) body.put("response_format",Map.of("type","json_object"));
        return http.post().uri("/chat/completions").contentType(MediaType.APPLICATION_JSON)
                .headers(h->h.setBearerAuth(key)).body(body);
    }

    public JsonNode structured(String system,JsonNode input) {
        JsonNode response;
        try {
            response=request(system,List.of(new Message("user",input.toString())),false)
                    .retrieve().body(JsonNode.class);
        } catch (RuntimeException e) { throw new BusinessException(ErrorCode.AI_UNAVAILABLE); }
        if (response==null) throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        var content=response.at("/choices/0/message/content");
        if (!"stop".equals(response.at("/choices/0/finish_reason").asText()) || !content.isTextual())
            throw new BusinessException(ErrorCode.AI_OUTPUT_INVALID);
        try {
            return json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(content.textValue());
        } catch (IOException e) { throw new BusinessException(ErrorCode.AI_OUTPUT_INVALID); }
    }

    public void stream(String system,List<Message> history,Consumer<String> delta) {
        try {
            request(system,history,true).exchange((req,response)->{
                if (!response.getStatusCode().is2xxSuccessful()) throw new IOException();
                try (var in=new BufferedReader(new InputStreamReader(response.getBody(),StandardCharsets.UTF_8))) {
                    boolean stop=false;
                    int length=0;
                    long end=System.nanoTime()+90_000_000_000L;
                    for (String line;(line=in.readLine())!=null;) {
                        if (System.nanoTime()>end || Thread.currentThread().isInterrupted()) throw new IOException();
                        if (!line.startsWith("data:")) continue;
                        String data=line.substring(5).strip();
                        if (data.equals("[DONE]")) {
                            if (stop && length>0) return true;
                            throw new IOException();
                        }
                        var choice=json.readTree(data).at("/choices/0");
                        String text=choice.at("/delta/content").asText("");
                        if (!text.isEmpty()) {
                            if ((length+=text.length())>14000) throw new IOException();
                            delta.accept(text);
                        }
                        if ("stop".equals(choice.path("finish_reason").asText())) stop=true;
                    }
                    throw new IOException();
                }
            });
        } catch (RuntimeException e) { throw new BusinessException(ErrorCode.AI_UNAVAILABLE); }
    }
}
