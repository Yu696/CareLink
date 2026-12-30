package org.carelink.yu.patient.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.yu.auth.LoginUser;
import org.carelink.yu.auth.SecurityUtils;
import org.carelink.yu.patient.dto.*;
import org.carelink.yu.patient.entity.Patient;
import org.carelink.yu.patient.entity.UserPatientRelation;
import org.carelink.yu.patient.enums.AccessPurpose;
import org.carelink.yu.patient.enums.RelationStatus;
import org.carelink.yu.patient.enums.RelationType;
import org.carelink.yu.patient.mapper.PatientMapper;
import org.carelink.yu.patient.mapper.UserPatientRelationMapper;
import org.carelink.yu.registration.entity.RegistrationOrder;
import org.carelink.yu.registration.enums.OrderStatus;
import org.carelink.yu.registration.mapper.RegistrationOrderMapper;
import org.carelink.yu.system.UserAccount;
import org.carelink.yu.system.UserMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PatientService {
    private static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Shanghai");
    private static final java.util.concurrent.atomic.AtomicInteger SEQ = new java.util.concurrent.atomic.AtomicInteger();

    private final PatientMapper patients;
    private final UserPatientRelationMapper relations;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final UserMapper users;
    private final RegistrationOrderMapper orders;

    // ---------- BASE-02 / BASE-03 ----------

    /** BASE-02：校验操作账号对就诊人的访问权。 */
    public AccessCheck verifyAccess(Long actor, Long patientId, AccessPurpose purpose,
                                    Long registrationId, Long encounterId, Long applicationId) {
        return verifyAccess(actor, patientId, purpose, registrationId, encounterId, applicationId, null);
    }

    public AccessCheck verifyAccess(Long actor, Long patientId, AccessPurpose purpose,
                                    Long registrationId, Long encounterId, Long applicationId, String intakeRef) {
        if (patientId == null || purpose == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (actor == null) return AccessCheck.denied(patientId);
        Patient patient = patients.selectById(patientId);
        if (patient == null || Boolean.TRUE.equals(patient.getDeleted())
                || !"ENABLED".equals(patient.getStatus())) {
            return AccessCheck.denied(patientId);
        }
        if (purpose.requiresRelation()) {
            String relationType = relations.findActiveRelationType(actor, patientId);
            return relationType == null
                    ? AccessCheck.denied(patientId)
                    : new AccessCheck(true, patientId, relationType);
        }
        if (purpose.requiresRegistration()) {
            if (registrationId == null) return AccessCheck.denied(patientId);
            RegistrationOrder order = orders.selectById(registrationId);
            if (order == null || !Objects.equals(order.getPatientId(), patientId)
                    || !OrderStatus.valueOf(order.getStatus()).validForVisit()) {
                return AccessCheck.denied(patientId);
            }
            return new AccessCheck(true, patientId, null);
        }
        // 沈组校验本地业务记录归属和责任范围。余组校验服务、人员及业务依据。
        if (org.carelink.yu.auth.ServiceIdentity.current() != org.carelink.yu.auth.ServiceIdentity.SHEN
                || !hasInpatientBasis(patientId, purpose, registrationId, encounterId, applicationId, intakeRef)
                || !isActiveClinician(actor, purpose)) {
            return AccessCheck.denied(patientId);
        }
        return new AccessCheck(true, patientId, null);
    }

    private boolean hasInpatientBasis(Long patientId, AccessPurpose purpose, Long registrationId,
                                      Long encounterId, Long applicationId, String intakeRef) {
        if (applicationId != null && applicationId <= 0 || encounterId != null && encounterId <= 0) return false;
        if (registrationId != null) {
            var order = orders.selectById(registrationId);
            if (order == null || !Objects.equals(patientId, order.getPatientId())
                    || !OrderStatus.valueOf(order.getStatus()).validForVisit()) return false;
        }
        return switch (purpose) {
            case INPATIENT_RECORD, NURSING -> encounterId != null;
            case INPATIENT_APPLICATION -> applicationId != null || registrationId != null
                    || (intakeRef != null && intakeRef.matches("[A-Za-z0-9_.:-]{1,64}"));
            default -> false;
        };
    }

    private boolean isActiveClinician(Long actor, AccessPurpose purpose) {
        String role = purpose == AccessPurpose.NURSING ? "NURSE" : "DOCTOR";
        return db.queryForObject("""
                SELECT COUNT(*) FROM sys_user u
                JOIN sys_user_role ur ON ur.user_id=u.id
                JOIN sys_role r ON r.id=ur.role_id
                WHERE u.id=? AND u.status='ENABLED' AND u.deleted=0 AND r.status='ENABLED' AND r.role_code=?
                AND ((r.role_code='DOCTOR' AND EXISTS (
                    SELECT 1 FROM doctor d WHERE d.user_id=u.id AND d.deleted=0 AND d.status='ACTIVE'))
                 OR (r.role_code='NURSE' AND EXISTS (
                    SELECT 1 FROM nurse n WHERE n.user_id=u.id AND n.deleted=0 AND n.status='ACTIVE'
                    AND n.nurse_type IN ('INPATIENT','BOTH'))))
                """, Integer.class, actor, role) > 0;
    }

    /** BASE-02：组内调用。REGISTRATION/TRIAGE 要求登录人与患者存在 ACTIVE 关系。 */
    public AccessCheck verifyAccess(Long actor, Long patientId, String purpose) {
        AccessPurpose parsed = AccessPurpose.parse(purpose);
        if (parsed == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return verifyAccess(actor, patientId, parsed, null, null, null);
    }

    public boolean hasActiveRelation(Long actor, Long patientId) {
        return actor != null && patientId != null
                && relations.findActiveRelationType(actor, patientId) != null;
    }

    public List<Long> activePatientIds(Long actor) {
        return actor == null ? List.of() : relations.activePatientIds(actor);
    }

    /** 仅本人（已核验且有效，代办不算），供双通道签到等需区分操作人类型的场景使用。 */
    public boolean isSelf(Long actor, Long patientId) {
        return actor != null && patientId != null
                && relations.countVerifiedActiveSelf(actor, patientId) >= 1;
    }

    /** 同一就诊人下单/候补转单前锁定患者行，串行检查有效预约区间。 */
    public void lockPatient(Long patientId) {
        if (patientId != null) patients.lockById(patientId);
    }

    /** BASE-03：按用途裁剪患者基础资料，调用前重新验权。 */
    public PatientBasic getBasic(Long actor, Long patientId, AccessPurpose purpose,
                                 Long registrationId, Long encounterId, Long applicationId) {
        return getBasic(actor, patientId, purpose, registrationId, encounterId, applicationId, null);
    }

    public PatientBasic getBasic(Long actor, Long patientId, AccessPurpose purpose,
                                 Long registrationId, Long encounterId, Long applicationId, String intakeRef) {
        AccessCheck access = verifyAccess(actor, patientId, purpose, registrationId, encounterId, applicationId, intakeRef);
        if (!access.allowed()) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        Patient patient = requirePatient(patientId);
        return basic(patient, purpose);
    }

    public PatientBasic getBasic(Long actor, Long patientId, AccessPurpose purpose) {
        return getBasic(actor, patientId, purpose, null, null, null);
    }

    public PatientBasic getBasic(Long actor, Long patientId, String purpose) {
        AccessPurpose parsed = AccessPurpose.parse(purpose);
        if (parsed == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        return getBasic(actor, patientId, parsed, null, null, null);
    }

    /** 组内建单/候补取姓名、手机号快照。 */
    public Patient getAccessiblePatient(Long actor, Long patientId) {
        AccessCheck access = verifyAccess(actor, patientId, AccessPurpose.REGISTRATION, null, null, null);
        if (!access.allowed()) throw new BusinessException(ErrorCode.PATIENT_NOT_RELATED);
        return requirePatient(patientId);
    }

    /** COM-18：只验证已核验且有效的本人关系，代办不算。 */
    public SelfCheck verifySelf(Long patientId, Long actor) {
        if (patientId == null || actor == null) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        Patient patient = patients.selectById(patientId);
        if (patient == null || Boolean.TRUE.equals(patient.getDeleted())) {
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        }
        if (relations.countVerifiedActiveSelf(actor, patientId) < 1) {
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        }
        return new SelfCheck(true);
    }

    public List<PatientBasic> batchBasic(Long actor, String purpose, List<BatchAccessRequest.Item> items) {
        AccessPurpose parsed = AccessPurpose.parse(purpose);
        if (parsed == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
        if (items == null || items.isEmpty()) throw new BusinessException(ErrorCode.COMMON_INVALID);
        List<PatientBasic> result = new ArrayList<>();
        for (var item : items) {
            if (item == null || item.patientId() == null) throw new BusinessException(ErrorCode.COMMON_INVALID);
            if (parsed == AccessPurpose.INPATIENT_APPLICATION && item.applicationId() == null)
                throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
            AccessCheck access = verifyAccess(actor, item.patientId(), parsed,
                    item.registrationId(), item.encounterId(), item.applicationId());
            if (!access.allowed()) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
            result.add(basic(requirePatient(item.patientId()), parsed));
        }
        return result;
    }

    // ---------- PAT-01 ~ PAT-08 ----------

    public List<RelationView> listRelations(String view, String status) {
        LoginUser login = SecurityUtils.currentUser();
        String mode = view == null || view.isBlank() ? "MINE" : view;
        if (!mode.equals("MINE") && !mode.equals("INCOMING")) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        boolean admin = login.hasRole("ADMIN");
        List<UserPatientRelation> rows;
        if (mode.equals("MINE")) {
            rows = relations.selectList(Wrappers.<UserPatientRelation>lambdaQuery()
                    .eq(UserPatientRelation::getUserId, login.userId())
                    .eq(status != null && !status.isBlank(), UserPatientRelation::getStatus, status)
                    .orderByDesc(UserPatientRelation::getIsDefault)
                    .orderByDesc(UserPatientRelation::getCreateTime));
        } else {
            if (status == null || status.isBlank()) status = RelationStatus.PENDING.name();
            var query = Wrappers.<UserPatientRelation>lambdaQuery()
                    .eq(UserPatientRelation::getStatus, status)
                    .orderByAsc(UserPatientRelation::getCreateTime);
            if (!admin) {
                List<Long> patientIds = relations.activeSelfPatientIds(login.userId());
                if (patientIds.isEmpty()) return List.of();
                query.in(UserPatientRelation::getPatientId, patientIds);
            }
            rows = relations.selectList(query);
        }
        List<RelationView> views = new ArrayList<>();
        for (var row : rows) views.add(toRelationView(row, mode, admin));
        return views;
    }

    public PatientView getPatient(Long patientId) {
        LoginUser login = SecurityUtils.currentUser();
        Patient patient = requirePatient(patientId);
        boolean admin = login.hasRole("ADMIN");
        String relationType = relations.findActiveRelationType(login.userId(), patientId);
        if (!admin && relationType == null) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        boolean full = admin || RelationType.SELF.name().equals(relationType);
        return toView(patient, full);
    }

    @Transactional
    public PatientCreated create(PatientCreateRequest req) {
        LoginUser login = SecurityUtils.currentUser();
        boolean admin = login.hasRole("ADMIN");
        long targetUserId;
        boolean adminAssist = admin && req.userId() != null;
        if (adminAssist) {
            UserAccount target = users.selectById(req.userId());
            if (target == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
            targetUserId = target.getId();
        } else {
            if (req.userId() != null && !Objects.equals(req.userId(), login.userId())) {
                throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
            }
            targetUserId = login.userId();
        }
        relations.lockUser(targetUserId);

        Patient patient = new Patient();
        patient.setPatientNo(nextNo("P"));
        patient.setPatientName(req.patientName().strip());
        patient.setGender(req.gender());
        patient.setBirthDate(req.birthDate());
        patient.setIdCard(req.idCard());
        patient.setPhone(trimToNull(req.phone()));
        patient.setAddress(trimToNull(req.address()));
        patient.setEmergencyContact(trimToNull(req.emergencyContact()));
        patient.setEmergencyPhone(trimToNull(req.emergencyPhone()));
        patient.setInsuranceType(trimToNull(req.insuranceType()));
        patient.setStatus("ENABLED");
        patient.setDeleted(false);
        patients.insert(patient);

        UserPatientRelation relation = new UserPatientRelation();
        relation.setUserId(targetUserId);
        relation.setPatientId(patient.getId());
        relation.setRelationType(req.relationType());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        boolean active;
        if (adminAssist) {
            active = true;
            relation.setVerifiedAt(now);
            relation.setVerifiedBy(login.userId());
        } else if (RelationType.SELF.name().equals(req.relationType())) {
            // 演示约定：PAT-03 创建自己的全新档案可直接建立 ACTIVE 的 SELF。
            active = true;
            relation.setVerifiedAt(now);
            relation.setVerifiedBy(login.userId());
        } else {
            // 新建代办档案进入 PENDING，交管理员核验。
            active = false;
        }
        relation.setStatus(active ? RelationStatus.ACTIVE.name() : RelationStatus.PENDING.name());
        relation.setIsDefault(active && countActiveDefaults(targetUserId) == 0);
        try {
            relations.insert(relation);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return new PatientCreated(patient.getId(), patient.getPatientNo(), relation.getId(), relation.getStatus());
    }

    @Transactional
    public PatientView update(Long patientId, PatientEditRequest req) {
        if (req.empty()) throw new BusinessException(ErrorCode.COMMON_INVALID);
        LoginUser login = SecurityUtils.currentUser();
        boolean admin = login.hasRole("ADMIN");
        Patient patient = requirePatient(patientId);
        boolean self = relations.countActiveRelation(login.userId(), patientId, RelationType.SELF.name()) > 0;
        if (!admin && !self) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        if (!admin && req.hasIdentityFields()) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        if (req.patientName() != null && req.patientName().isBlank()) {
            throw new BusinessException(ErrorCode.COMMON_INVALID);
        }
        var update = Wrappers.<Patient>lambdaUpdate().eq(Patient::getId, patientId);
        boolean changed = false;
        if (req.phone() != null) { update.set(Patient::getPhone, req.phone()); changed = true; }
        if (req.address() != null) { update.set(Patient::getAddress, req.address()); changed = true; }
        if (req.emergencyContact() != null) { update.set(Patient::getEmergencyContact, req.emergencyContact()); changed = true; }
        if (req.emergencyPhone() != null) { update.set(Patient::getEmergencyPhone, req.emergencyPhone()); changed = true; }
        if (req.insuranceType() != null) { update.set(Patient::getInsuranceType, req.insuranceType()); changed = true; }
        if (admin) {
            if (req.patientName() != null) { update.set(Patient::getPatientName, req.patientName().strip()); changed = true; }
            if (req.birthDate() != null) { update.set(Patient::getBirthDate, req.birthDate()); changed = true; }
            if (req.gender() != null) { update.set(Patient::getGender, req.gender()); changed = true; }
        }
        if (!changed) throw new BusinessException(ErrorCode.COMMON_INVALID);
        patients.update(null, update);
        return toView(requirePatient(patientId), true);
    }

    @Transactional
    public void revokeRelation(Long patientId, Long relationId) {
        LoginUser login = SecurityUtils.currentUser();
        requirePatient(patientId);
        boolean admin = login.hasRole("ADMIN");
        UserPatientRelation target;
        if (relationId != null) {
            target = relations.lockById(relationId);
            if (target == null || !Objects.equals(target.getPatientId(), patientId)) {
                throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
            }
            boolean self = relations.countActiveRelation(login.userId(), patientId, RelationType.SELF.name()) > 0;
            if (!admin && !self) throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        } else {
            target = relations.findPair(login.userId(), patientId);
            if (target == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        }
        if (RelationStatus.REVOKED.name().equals(target.getStatus())) return;
        relations.update(null, Wrappers.<UserPatientRelation>lambdaUpdate()
                .eq(UserPatientRelation::getId, target.getId())
                .set(UserPatientRelation::getStatus, RelationStatus.REVOKED.name())
                .set(UserPatientRelation::getIsDefault, false));
    }

    @Transactional
    public DefaultResult setDefault(Long patientId) {
        LoginUser login = SecurityUtils.currentUser();
        requirePatient(patientId);
        relations.lockUser(login.userId());
        UserPatientRelation target = relations.findActivePair(login.userId(), patientId);
        if (target == null) throw new BusinessException(ErrorCode.COMMON_UNPROCESSABLE, "当前账号没有该就诊人的有效关系");
        relations.update(null, Wrappers.<UserPatientRelation>lambdaUpdate()
                .eq(UserPatientRelation::getUserId, login.userId())
                .eq(UserPatientRelation::getStatus, RelationStatus.ACTIVE.name())
                .eq(UserPatientRelation::getIsDefault, true)
                .set(UserPatientRelation::getIsDefault, false));
        relations.update(null, Wrappers.<UserPatientRelation>lambdaUpdate()
                .eq(UserPatientRelation::getId, target.getId())
                .set(UserPatientRelation::getIsDefault, true));
        return new DefaultResult(patientId, true);
    }

    @Transactional
    public RelationResult bind(BindRequest req) {
        LoginUser login = SecurityUtils.currentUser();
        if (!RelationType.valid(req.relationType())) throw new BusinessException(ErrorCode.COMMON_INVALID);
        Long patientId = patients.findIdByNo(req.patientNo().strip());
        if (patientId == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        requirePatient(patientId);
        relations.lockUser(login.userId());
        UserPatientRelation existing = relations.findPair(login.userId(), patientId);
        if (existing != null) {
            if (RelationStatus.ACTIVE.name().equals(existing.getStatus())) {
                throw new BusinessException(ErrorCode.COMMON_CONFLICT, "已绑定该就诊人");
            }
            // 再次申请复用原关系行并清空旧确认信息。
            relations.update(null, Wrappers.<UserPatientRelation>lambdaUpdate()
                    .eq(UserPatientRelation::getId, existing.getId())
                    .set(UserPatientRelation::getRelationType, req.relationType())
                    .set(UserPatientRelation::getStatus, RelationStatus.PENDING.name())
                    .set(UserPatientRelation::getIsDefault, false)
                    .set(UserPatientRelation::getVerifiedAt, null)
                    .set(UserPatientRelation::getVerifiedBy, null));
            return new RelationResult(existing.getId(), RelationStatus.PENDING.name(), null);
        }
        UserPatientRelation relation = new UserPatientRelation();
        relation.setUserId(login.userId());
        relation.setPatientId(patientId);
        relation.setRelationType(req.relationType());
        relation.setIsDefault(false);
        relation.setStatus(RelationStatus.PENDING.name());
        try {
            relations.insert(relation);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT);
        }
        return new RelationResult(relation.getId(), RelationStatus.PENDING.name(), null);
    }

    @Transactional
    public RelationResult confirm(Long relationId, boolean approved) {
        LoginUser login = SecurityUtils.currentUser();
        UserPatientRelation relation = relations.lockById(relationId);
        if (relation == null) throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        if (!RelationStatus.PENDING.name().equals(relation.getStatus())) {
            throw new BusinessException(ErrorCode.COMMON_CONFLICT, "该申请已处理");
        }
        if (Objects.equals(relation.getUserId(), login.userId())) {
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN, "申请人不得自行审批");
        }
        boolean admin = login.hasRole("ADMIN");
        if (RelationType.SELF.name().equals(relation.getRelationType()) && !admin) {
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN, "申请本人关系仅管理员可核验");
        }
        if (!admin && relations.countVerifiedActiveSelf(login.userId(), relation.getPatientId()) < 1) {
            throw new BusinessException(ErrorCode.COMMON_FORBIDDEN);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (approved) {
            if (RelationType.SELF.name().equals(relation.getRelationType())
                    && relations.countActiveRelation(relation.getUserId(), relation.getPatientId(),
                    RelationType.SELF.name()) > 0) {
                throw new BusinessException(ErrorCode.COMMON_CONFLICT, "该就诊人已存在有效本人关系");
            }
            try {
                relations.update(null, Wrappers.<UserPatientRelation>lambdaUpdate()
                        .eq(UserPatientRelation::getId, relationId)
                        .eq(UserPatientRelation::getStatus, RelationStatus.PENDING.name())
                        .set(UserPatientRelation::getStatus, RelationStatus.ACTIVE.name())
                        .set(UserPatientRelation::getVerifiedAt, now)
                        .set(UserPatientRelation::getVerifiedBy, login.userId()));
            } catch (DuplicateKeyException e) {
                throw new BusinessException(ErrorCode.COMMON_CONFLICT);
            }
            return new RelationResult(relationId, RelationStatus.ACTIVE.name(),
                    now.toInstant(ZoneOffset.UTC));
        }
        relations.update(null, Wrappers.<UserPatientRelation>lambdaUpdate()
                .eq(UserPatientRelation::getId, relationId)
                .eq(UserPatientRelation::getStatus, RelationStatus.PENDING.name())
                .set(UserPatientRelation::getStatus, RelationStatus.REVOKED.name())
                .set(UserPatientRelation::getVerifiedBy, login.userId())
                .set(UserPatientRelation::getVerifiedAt, null));
        return new RelationResult(relationId, RelationStatus.REVOKED.name(), null);
    }

    // ---------- helpers ----------

    private Patient requirePatient(Long patientId) {
        Patient patient = patients.selectById(patientId);
        if (patient == null || Boolean.TRUE.equals(patient.getDeleted())) {
            throw new BusinessException(ErrorCode.COMMON_NOT_FOUND);
        }
        return patient;
    }

    private long countActiveDefaults(long userId) {
        return relations.selectCount(Wrappers.<UserPatientRelation>lambdaQuery()
                .eq(UserPatientRelation::getUserId, userId)
                .eq(UserPatientRelation::getStatus, RelationStatus.ACTIVE.name())
                .eq(UserPatientRelation::getIsDefault, true));
    }

    private RelationView toRelationView(UserPatientRelation row, String mode, boolean admin) {
        boolean active = RelationStatus.ACTIVE.name().equals(row.getStatus());
        Patient patient = patients.selectById(row.getPatientId());
        String patientName = patient == null ? null : patient.getPatientName();
        if (active) {
            return new RelationView(row.getId(), row.getRelationType(), row.getStatus(), row.getIsDefault(),
                    row.getPatientId(), patient == null ? null : patient.getPatientNo(), patientName,
                    null, null, instant(row.getCreateTime()));
        }
        UserAccount applicant = users.selectById(row.getUserId());
        String applicantName = applicant == null ? null
                : (applicant.getRealName() == null || applicant.getRealName().isBlank()
                ? applicant.getUsername() : applicant.getRealName());
        return new RelationView(row.getId(), row.getRelationType(), row.getStatus(), false,
                null, null, maskName(patientName), row.getUserId(), applicantName,
                instant(row.getCreateTime()));
    }

    private PatientView toView(Patient p, boolean full) {
        return new PatientView(p.getId(), p.getPatientNo(), p.getPatientName(), p.getGender(), p.getBirthDate(),
                maskPhone(p.getPhone()),
                full ? p.getInsuranceType() : null,
                full ? p.getAddress() : null,
                full ? p.getEmergencyContact() : null,
                full ? maskPhone(p.getEmergencyPhone()) : null);
    }

    private PatientBasic basic(Patient p, AccessPurpose purpose) {
        Integer age = null;
        String ageUnit = null;
        if (p.getBirthDate() != null) {
            LocalDate today = LocalDate.now(HOSPITAL_ZONE);
            if (!p.getBirthDate().isAfter(today)) {
                long months = ChronoUnit.MONTHS.between(p.getBirthDate(), today);
                if (months >= 12) {
                    age = Period.between(p.getBirthDate(), today).getYears();
                    ageUnit = "YEAR";
                } else if (months >= 1) {
                    age = (int) months;
                    ageUnit = "MONTH";
                } else {
                    age = (int) ChronoUnit.DAYS.between(p.getBirthDate(), today);
                    ageUnit = "DAY";
                }
            }
        }
        if (purpose == AccessPurpose.TRIAGE) {
            return new PatientBasic(p.getId(), null, null, p.getGender(), null, age, ageUnit, null);
        }
        if (purpose == AccessPurpose.REGISTRATION) {
            return new PatientBasic(p.getId(), p.getPatientNo(), p.getPatientName(), p.getGender(),
                    p.getBirthDate(), age, ageUnit, null);
        }
        return new PatientBasic(p.getId(), p.getPatientNo(), p.getPatientName(), p.getGender(),
                p.getBirthDate(), age, ageUnit, p.getInsuranceType());
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String s = value.strip();
        return s.isEmpty() ? null : s;
    }

    private static String nextNo(String prefix) {
        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")
                .format(LocalDateTime.now(ZoneOffset.UTC));
        int seq = Math.floorMod(SEQ.getAndIncrement(), 1000);
        return prefix + stamp + String.format("%03d", seq);
    }

    private static String maskName(String name) {
        if (name == null || name.isBlank()) return name;
        if (name.length() == 1) return "*";
        return name.charAt(0) + "*".repeat(name.length() - 1);
    }

    public static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return phone;
        return phone.length() < 8 ? "****" : phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }
}
