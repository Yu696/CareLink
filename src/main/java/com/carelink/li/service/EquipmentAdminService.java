package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.carelink.li.common.*;
import com.carelink.li.dto.EquipmentAdmin.*;
import com.carelink.li.entity.MedicalEquipment;
import com.carelink.li.mapper.EquipmentAdminMapper;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.port.ExamWorkstationClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;

import static com.carelink.li.dto.ExamLine.id;

@Service
public class EquipmentAdminService {
    private final EquipmentAdminMapper equipment;
    private final ExamLineMapper line;
    private final ExamWorkstationClient yu;
    private final IdempotencyService replay;
    private final TransactionTemplate tx;
    private final String token;

    public EquipmentAdminService(EquipmentAdminMapper equipment, ExamLineMapper line, ExamWorkstationClient yu,
            IdempotencyService replay, PlatformTransactionManager manager,
            @Value("${CARELINK_EQUIPMENT_READ_TOKEN:}") String token) {
        this.equipment = equipment;
        this.line = line;
        this.yu = yu;
        this.replay = replay;
        this.token = token;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public void requireInternal(String auth) {
        if (token.isBlank()) throw new BizException(ErrorCode.UNAVAILABLE, "未配置仪器只读凭据");
        if (auth == null || !MessageDigest.isEqual(("Bearer " + token).getBytes(StandardCharsets.UTF_8),
                auth.getBytes(StandardCharsets.UTF_8))) throw new BizException(ErrorCode.UNAUTHORIZED);
    }

    public List<State> list(Filter f) {
        if ((f.departmentId() != null && f.departmentId() <= 0)
                || (f.medicalTechnologyId() != null && f.medicalTechnologyId() <= 0))
            throw new BizException(ErrorCode.INVALID);
        return equipment.list(f);
    }

    public State state(long equipmentId) {
        State state = equipment.state(equipmentId);
        if (state == null) throw new BizException(ErrorCode.NOT_FOUND);
        return state;
    }

    public Detail detail(long equipmentId) {
        return new Detail(state(equipmentId),equipment.projects(equipmentId));
    }

    public Detail save(String auth, String key, Long equipmentId, Form form) {
        long actor = yu.equipmentAdmin(auth);
        long dept = id(form.departmentId());
        yu.requireDepartment(auth, dept);
        if (equipmentId == null) {
            return write(actor, key, "CREATE", form, () -> {
                long generated = IdWorker.getId();
                equipment.create(generated,form);
                return detail(generated);
            });
        }
        return write(actor, key, "EDIT", List.of(equipmentId,form), () -> {
            var row = lock(equipmentId);
            if (row.getDepartmentId() != dept) throw conflict("不可直接跨科室转移仪器");
            if (!row.getEquipType().equals(form.equipType())) {
                idle(row);
                if (!equipment.projects(equipmentId).isEmpty()) throw conflict("请先解除项目关联再修改类型");
            }
            if (!Objects.equals(row.getLocation(),form.location()) || !Objects.equals(row.getServiceZone(),form.serviceZone()))
                idle(row);
            equipment.edit(equipmentId,form);
            return detail(equipmentId);
        });
    }

    public Detail enable(String auth,String key,long equipmentId,boolean enabled) {
        long actor = yu.equipmentAdmin(auth);
        if (enabled) yu.requireDepartment(auth,id(state(equipmentId).departmentId()));
        return write(actor,key,"ENABLE",List.of(equipmentId,enabled), () -> {
            var row = lock(equipmentId);
            if (row.getEnabled() != enabled) {
                idle(row);
                equipment.enable(equipmentId,enabled);
            }
            return detail(equipmentId);
        });
    }

    public Detail bind(String auth,String key,long equipmentId,Long doctor) {
        long actor = yu.equipmentAdmin(auth);
        if (doctor != null) {
            long dept = id(state(equipmentId).departmentId());
            yu.requireDepartment(auth,dept);
            if (yu.usesLocalExamSession(auth)) {
                if (line.staff(doctor) == null) {
                    throw new BizException(ErrorCode.FORBIDDEN, "检查医生当前不在岗或资格无效");
                }
            } else {
                yu.qualify(new ExamLineMapper.Staff(doctor,dept));
            }
        }
        return write(actor,key,"DOCTOR",Arrays.asList(equipmentId,doctor), () -> {
            var row = lock(equipmentId);
            if (doctor != null && !row.getDepartmentId().equals(equipment.doctorDepartment(doctor)))
                throw new BizException(ErrorCode.UNPROCESSABLE,"检查医生不属于该科室");
            if (!Objects.equals(doctor,row.getDutyDoctorId())) {
                idle(row);
                equipment.bind(equipmentId,doctor);
            }
            return detail(equipmentId);
        });
    }

    public Detail associate(String auth,String key,long equipmentId,long project,boolean enabled) {
        long actor = yu.equipmentAdmin(auth);
        return write(actor,key,"PROJECT",List.of(equipmentId,project,enabled), () -> {
            var row = lock(equipmentId);
            if (enabled) {
                if (!Objects.equals(project,equipment.compatible(equipmentId,project)))
                    throw new BizException(ErrorCode.UNPROCESSABLE,"项目须已启用，科室和仪器类型须匹配");
                equipment.link(IdWorker.getId(),equipmentId,project);
            } else {
                idle(row);
                if (equipment.unlink(equipmentId,project)==0) throw new BizException(ErrorCode.NOT_FOUND);
            }
            return detail(equipmentId);
        });
    }

    private Detail write(long actor,String key,String action,Object payload,Supplier<Detail> work) {
        try {
            return tx.execute(status -> {
                equipment.lockActor(IdWorker.getId(),Long.toString(actor));
                return replay.execute("EQUIPMENT:"+actor,"ADMIN-"+action,key,payload,Detail.class,work);
            });
        } catch (DuplicateKeyException e) {
            throw conflict("仪器编码已存在");
        }
    }

    private MedicalEquipment lock(long equipmentId) {
        var row = equipment.lock(equipmentId);
        if (row == null) throw new BizException(ErrorCode.NOT_FOUND);
        return row;
    }

    private void idle(MedicalEquipment row) {
        if ("BUSY".equals(row.getEquipState()) || line.load(row.getId()) != 0)
            throw conflict("仪器忙碌或有候检任务，请先完成检查或通过工作站处理重派");
    }

    private static BizException conflict(String reason) {
        return new BizException(ErrorCode.CONFLICT,reason);
    }
}
