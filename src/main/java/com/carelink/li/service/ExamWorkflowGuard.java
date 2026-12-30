package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.config.InternalServiceAuth;
import com.carelink.li.dto.ExamAssignRequest;
import com.carelink.li.dto.ExamAssignResponse;
import com.carelink.li.dto.ExamReport.ReadScope;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.mapper.ExamTaskLockMapper;
import com.carelink.li.port.ExamWorkstationClient;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import static com.carelink.li.dto.ExamLine.id;

/** 只维护工作站授权、队列锁及叫号所需回执。分配、AI 与远端回写均由组内统一服务完成。 */
@Component
public class ExamWorkflowGuard {
    private final ExamQueueService queue;
    private final ExamLineMapper line;
    private final ExamTaskLockMapper locks;
    private final ExamWorkstationClient client;
    private final IdempotencyService replay;
    private final InternalServiceAuth serviceAuth;
    private final ExamReadGrant grants;

    public ExamWorkflowGuard(ExamQueueService queue, ExamLineMapper line, ExamTaskLockMapper locks,
             ExamWorkstationClient client, IdempotencyService replay,
             InternalServiceAuth serviceAuth, ExamReadGrant grants) {
        this.queue = queue;
        this.line = line;
        this.locks = locks;
        this.client = client;
        this.replay = replay;
        this.serviceAuth = serviceAuth;
        this.grants = grants;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ExamAssignResponse assign(String auth, String key, ExamAssignRequest input,
                                     Supplier<ExamAssignResponse> delegate) {
        if (input == null) throw new BizException(ErrorCode.INVALID);
        long request = id(input.examRequestId());
        var staff = ExamDispatchScope.resolve(request, () -> queue.operator(auth, key));
        // 单项 LI-WS-02 也允许具备 ALL 权限的在岗医生分诊。只在分配入口扩展范围。
        if (staff instanceof ExamLineMapper.Staff doctor && Long.valueOf(doctor.doctorId()).equals(line.allScope(doctor.doctorId()))) {
            Long department = line.department(request);
            if (department == null) throw new BizException(ErrorCode.NOT_FOUND);
            staff = new ExamLineMapper.TriageOperator(request, department, doctor.doctorId());
        }
        if (line.lockDepartment(staff.departmentId()) == null || !staff.authorized(line))
            throw new BizException(ErrorCode.FORBIDDEN);
        var task = queue.locked(request,staff);
        var q = locks.queue(request);
        String revision = line.revision(input.examRequestId());
        if ((revision != null && revision.startsWith("H")) || q == null ||
                !"WAITING".equals(q.getQueueState()) || !Objects.equals(q.getEquipmentId(),task.getEquipmentId())
                || !Objects.equals(q.getPatientId(),task.getPatientId())
                || !Objects.equals(q.getRegistrationId(),task.getRegistrationId()))
            throw conflict("队列已变化或待撤销");
        String receipt = ExamLineMapper.syncKey(request,revision);
        boolean fresh = task.getEquipmentId() == null;
        if (fresh) {
            if (!"CHECKED_IN".equals(task.getExamState())) throw conflict("请先签到入队");
            if (revision == null) client.checkIn(request,task.getRegistrationId());
        } else if (!"ASSIGNED".equals(task.getExamState()) || line.acknowledged(receipt)==0) {
            throw conflict("原分诊回写未确认，请核对原任务");
        }
        var candidates = line.lockCandidates(task.getMedicalTechnologyId());
        if (candidates.isEmpty()) throw conflict("无匹配的在岗仪器");
        if (fresh) {
            var doctors = candidates.stream().map(ExamLineMapper.Device::doctorId)
                    .collect(java.util.stream.Collectors.toSet());
            if (!client.eligible(doctors, staff.departmentId()).containsAll(doctors))
                throw conflict("值守资格发生变化，请核对仪器绑定与人员在岗状态");
            if (line.unstaffedCandidates(task.getMedicalTechnologyId()) > 0)
                throw conflict("存在已标记上岗但缺少有效值守医生的仪器，请先核对");
        }
        var result = delegate.get();
        var saved = locks.execution(request);
        var savedQueue = locks.queue(request);
        long selected = id(result.equipmentId());
        if (!input.examRequestId().equals(result.examRequestId()) || saved == null || savedQueue == null
                || !"ASSIGNED".equals(saved.getExamState()) || !Objects.equals(saved.getEquipmentId(),selected)
                || !Objects.equals(savedQueue.getEquipmentId(),selected)
                || candidates.stream().noneMatch(d -> d.equipmentId()==selected))
            throw conflict("分诊与当前队列或在岗状态不一致，请核对任务");
        if (fresh) {
            line.markConfirmed(IdWorker.getId(),receipt,replay.hash(List.of(input.examRequestId(),result.equipmentId(),result.assignReason())));
        }
        return result;
    }

    public void requireOrder(HttpServletRequest request,String order) {
        // 仅受控的站内整单提交可以调用生成服务。外部读取仍走原服务身份和患者授权。
        if (ExamDeskService.submitting(request, id(order))) return;
        serviceAuth.require(request);
        // 控制器已解析 Grant 时沿用 examReadScope；未接入时在此补解析，避免外部读取直接 403。
        if (!(request.getAttribute("examReadScope") instanceof ReadScope))
            grants.authorize(request);
        if (!(request.getAttribute("examReadScope") instanceof ReadScope scope))
            throw new BizException(ErrorCode.FORBIDDEN);
        if (!line.authorizedOrder(id(order),scope.registrationId(),scope.patientId()))
            throw new BizException(ErrorCode.NOT_FOUND);
    }

    private static BizException conflict(String message) {
        return new BizException(ErrorCode.CONFLICT,message);
    }
}
