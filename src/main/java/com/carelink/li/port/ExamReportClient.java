package com.carelink.li.port;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamLine;
import com.carelink.li.entity.ExamExecution;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class ExamReportClient {
    private final RestClient http;
    private final String yu;
    private final String shen;
    private final String yuToken;
    private final String shenToken;

    public ExamReportClient(@Value("${CARELINK_EXAM_YU_URL:}") String yu,
                            @Value("${CARELINK_EXAM_SHEN_URL:}") String shen,
                            @Value("${CARELINK_EXAM_YU_TOKEN:}") String yuToken,
                            @Value("${CARELINK_EXAM_SHEN_TOKEN:}") String shenToken) {
        this.yu = yu;
        this.shen = shen;
        this.yuToken = yuToken;
        this.shenToken = shenToken;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(5000);
        http = RestClient.builder().requestFactory(factory).requestInterceptor(new ExamHttpTrace()).build();
    }

    public String upload(long request, byte[] bytes, String key) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("bizType", "REPORT");
        form.add("bizId", Long.toString(request));
        form.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return "report"; }
        });
        var file = exchange(http.post().uri(yu + "/internal/v1/files")
                .headers(h -> h.set("X-Service-Token", yuToken)).header("Idempotency-Key", key)
                .contentType(MediaType.MULTIPART_FORM_DATA).body(form));
        String id = file.path("fileId").textValue();
        verify(file, request, id);
        return id;
    }

    public void checkFile(long request, String fileId) {
        ExamLine.id(fileId);
        var file = exchange(http.get().uri(yu + "/internal/v1/files/{id}?bizType=REPORT&bizId={request}",
                fileId, request).headers(h -> h.set("X-Service-Token", yuToken)));
        verify(file, request, fileId);
    }

    private void verify(JsonNode file, long request, String fileId) {
        if (fileId == null || !fileId.equals(file.path("fileId").textValue())
                || !"REPORT".equals(file.path("bizType").textValue())
                || !Long.toString(request).equals(file.path("bizId").textValue())) {
            throw new BizException(ErrorCode.FORBIDDEN, "文件与检查分项不匹配");
        }
        ExamLine.id(fileId);
    }

    public void sync(long id, Map<String, String> payload, String key) {
        exchange(http.post().uri(shen + "/internal/shen/v1/exam-requests/{id}/execution", id)
                .headers(h -> h.setBearerAuth(shenToken)).header("Idempotency-Key", key).body(payload));
    }

    public static Map<String, String> payload(ExamExecution row) {
        var data = new LinkedHashMap<String, String>();
        data.put("examState", row.getExamState());
        data.put("equipmentId", row.getEquipmentId().toString());
        data.put("assignReason", row.getAssignReason());
        data.put("executorDoctorId", row.getExecutorDoctorId().toString());
        if ("DONE".equals(row.getExamState())) {
            data.put("examResult", row.getExamResult());
            data.put("resultFileId", row.getResultFileId().toString());
            data.put("finishTime", row.getFinishTime().toString());
        }
        return data;
    }

    private JsonNode exchange(RestClient.RequestHeadersSpec<?> request) {
        try {
            var response = request.retrieve().body(JsonNode.class);
            if (response != null && response.path("code").asInt() == 200) return response.path("data");
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 409) throw new BizException(ErrorCode.CONFLICT);
            if (e.getStatusCode().value() == 403 || e.getStatusCode().value() == 404) {
                throw new BizException(ErrorCode.FORBIDDEN);
            }
        } catch (RestClientException ignored) {
            // 不向前端或日志暴露文件内容、上游响应正文和凭据。
        }
        throw new BizException(ErrorCode.UNAVAILABLE, "外部服务未确认，请使用原幂等键重试");
    }
}
