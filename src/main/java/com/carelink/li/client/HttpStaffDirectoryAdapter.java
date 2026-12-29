package com.carelink.li.client;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.CareLinkClientProperties;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.port.StaffDirectoryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Optional;

/**
 * 余组 COM-07 HTTP 适配器：GET /internal/v1/doctors/{doctorId}?departmentId=&amp;roleCode=。
 * 使用李组服务凭据；404 表示该医生/岗位/科室不匹配，不当作资格通过。
 */
public class HttpStaffDirectoryAdapter implements StaffDirectoryPort {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String serviceToken;

    public HttpStaffDirectoryAdapter(CareLinkClientProperties properties, ObjectMapper objectMapper) {
        CareLinkClientProperties.Yu yu = properties.getYu();
        this.restClient = HttpJsonSupport.restClient(yu.getBaseUrl(), yu.getConnectTimeoutMs(),
                yu.getReadTimeoutMs());
        this.objectMapper = objectMapper;
        this.serviceToken = yu.getServiceToken();
    }

    @Override
    public Optional<DoctorBriefView> findDoctor(String doctorId, String roleCode, String departmentId) {
        try {
            String body = restClient.get()
                    .uri(uriBuilder -> {
                        uriBuilder.path("/internal/v1/doctors/{doctorId}");
                        if (roleCode != null) uriBuilder.queryParam("roleCode", roleCode);
                        if (departmentId != null) uriBuilder.queryParam("departmentId", departmentId);
                        return uriBuilder.build(doctorId);
                    })
                    .header("X-Service-Token", serviceToken)
                    .retrieve()
                    .body(String.class);
            JsonNode data = HttpJsonSupport.requireSuccessData(
                    HttpJsonSupport.readTree(objectMapper, body));
            return Optional.of(objectMapper.treeToValue(data, DoctorBriefView.class));
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) return Optional.empty();
            throw HttpJsonSupport.mapHttpFailure(e, "余组人员目录");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "余组人员目录查询失败");
        }
    }
}
