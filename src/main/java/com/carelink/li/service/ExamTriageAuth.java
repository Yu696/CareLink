package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.mapper.ExamLineMapper.Staff;
import org.springframework.stereotype.Service;

@Service
public class ExamTriageAuth {
    private final ExamQueueService queue;
    private final ExamLineMapper line;

    public ExamTriageAuth(ExamQueueService queue, ExamLineMapper line) {
        this.queue = queue;
        this.line = line;
    }

    public boolean all(long doctorId) {
        return doctorId > 0 && Long.valueOf(doctorId).equals(line.allScope(doctorId));
    }

    public Staff require(String authorization) {
        var doctor = queue.viewer(authorization);
        if (!all(doctor.doctorId())) throw new BizException(ErrorCode.FORBIDDEN, "仅在岗的全科室分诊医生可操作");
        return doctor;
    }
}
