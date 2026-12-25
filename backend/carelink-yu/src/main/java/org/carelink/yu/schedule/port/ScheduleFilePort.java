package org.carelink.yu.schedule.port;

import org.carelink.yu.auth.LoginUser;

/**
 * 排班导入调用文件服务（余）的组内端口：对应 BASE-10（save / read）。
 * 余交付真实 FileService 后注册为 Spring Bean 即可自动替换默认本地存储桩。
 */
public interface ScheduleFilePort {

    record StoredFile(Long fileId, String storageName) {
    }

    StoredFile save(byte[] content, String originalFilename, String contentType,
                    String bizType, Long bizId, LoginUser actor);

    byte[] read(String storageName, LoginUser actor);
}
