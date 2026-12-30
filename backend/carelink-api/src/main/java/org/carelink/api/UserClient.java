package org.carelink.api;

import org.carelink.common.Result;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "carelink-yu", contextId = "carelinkUserClient")
public interface UserClient {
    @GetMapping("/internal/v1/users/{userId}")
    Result<UserSummary> getUser(@PathVariable("userId") String userId,
                                @RequestHeader("X-Service-Token") String serviceToken,
                                @RequestHeader("X-Request-Id") String traceId);
}
