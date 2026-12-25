package org.carelink.yu.schedule.port;

import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.schedule.support.ScheduleErrorCode;
import org.carelink.yu.schedule.support.ScheduleException;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * BASE-10 本地内存文件桩：在公共文件服务尚未交付前支撑 S033/S037/S038 全流程自测。
 */
@Component
public class LocalScheduleFilePort implements ScheduleFilePort {

    private final AtomicLong idSeq = new AtomicLong(900000L);
    private final Map<String, byte[]> files = new ConcurrentHashMap<>();

    @Override
    public StoredFile save(byte[] content, String originalFilename, String contentType,
                           String bizType, Long bizId, LoginUser actor) {
        String key = "schedule-import/" + UUID.randomUUID().toString().replace("-", "");
        files.put(key, content == null ? new byte[0] : content.clone());
        return new StoredFile(idSeq.incrementAndGet(), key);
    }

    @Override
    public byte[] read(String storageName, LoginUser actor) {
        byte[] data = files.get(storageName);
        if (data == null) {
            throw new ScheduleException(ScheduleErrorCode.NOT_FOUND, "导入源文件不存在或已失效");
        }
        return data.clone();
    }
}
