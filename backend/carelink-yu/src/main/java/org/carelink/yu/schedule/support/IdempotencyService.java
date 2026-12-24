package org.carelink.yu.schedule.support;

import java.util.function.Supplier;

/**
 * 幂等执行组件（本地内存桩）。语义：同一账号 + 同一操作 scope + 同一 Idempotency-Key：
 * - 首次执行并缓存结果；
 * - 相同请求内容重复提交返回原结果；
 * - 相同键但内容不同抛 409。
 * 若余后续在公共模块提供统一幂等组件，替换本接口实现即可。
 */
public interface IdempotencyService {

    <T> T execute(String scope, String key, Object requestPayload, Class<T> resultType, Supplier<T> action);
}
