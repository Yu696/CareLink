package com.carelink.li.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.carelink.li.dto.PharmacyQueueCallRequest;
import com.carelink.li.dto.PharmacyQueueEnqueueRequest;
import com.carelink.li.dto.PharmacyQueueEntryView;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.dto.ref.PharmacyCheckInView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.entity.IdempotencyRecord;
import com.carelink.li.entity.PharmacyQueue;
import com.carelink.li.mapper.IdempotencyRecordMapper;
import com.carelink.li.mapper.PharmacyQueueMapper;
import com.carelink.li.port.PharmacyCheckInPort;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.StaffDirectoryPort;
import com.carelink.li.service.PharmacyQueueService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * 真实 MySQL 集成验证（默认跳过，仅当环境变量 CARELINK_MYSQL_IT=true 且提供 DB_USERNAME/DB_PASSWORD 时运行）。
 * 验证 MyBatis-Plus 对 pharmacy_queue / pharmacist / idempotency_record 的真实 SQL 行为：
 * 入队 ASSIGN_ID 主键、签到时间 UTC 存储、重试不重排、幂等重放、按签到时间先到先得取队首并改为 CALLING。
 * 跨组端口用 Mockito 模拟（本机没有沈组/余组服务），测试结束清理自己写入的三张表数据。
 */
@EnabledIfEnvironmentVariable(named = "CARELINK_MYSQL_IT", matches = "true")
@SpringBootTest
class PharmacyQueueMySqlTest {

    @Autowired
    private PharmacyQueueService service;
    @Autowired
    private PharmacyQueueMapper queueMapper;
    @Autowired
    private IdempotencyRecordMapper recordMapper;

    @MockBean
    private PharmacyCheckInPort checkInPort;
    @MockBean
    private PrescriptionQueryPort prescriptionQueryPort;
    @MockBean
    private StaffDirectoryPort staffDirectoryPort;

    @Test
    void enqueueReplayListAndCallRunAgainstRealMySql() {
        String suffix = String.valueOf(System.nanoTime());
        String noLater = "ITCF" + suffix + "A";
        String noEarlier = "ITCF" + suffix + "B";
        String keyEnqueue1 = "it-enq-1-" + suffix;
        String keyEnqueueRetry = "it-enq-retry-" + suffix;
        String keyEnqueue2 = "it-enq-2-" + suffix;
        String keyCall = "it-call-" + suffix;
        List<String> keys = new ArrayList<String>(List.of(keyEnqueue1, keyEnqueueRetry, keyEnqueue2, keyCall));

        try {
            when(checkInPort.getCheckIn(noLater)).thenReturn(checkIn(noLater, "1001", "2026-12-21T16:10:00+08:00"));
            when(checkInPort.getCheckIn(noEarlier)).thenReturn(checkIn(noEarlier, "1002", "2026-12-21T16:05:00+08:00"));
            when(prescriptionQueryPort.getPrescription(noLater))
                    .thenReturn(prescription(noLater, "88", "1001", "CHECKED_IN"));
            when(prescriptionQueryPort.getPrescription(noEarlier))
                    .thenReturn(prescription(noEarlier, "89", "1002", "CHECKED_IN"));
            DoctorBriefView.Department pharmacy = new DoctorBriefView.Department("30", "药学部", true, null);
            when(staffDirectoryPort.findDoctor("41", "PHARMACIST", "30"))
                    .thenReturn(Optional.of(new DoctorBriefView("41", "药师甲", "主管药师", null,
                            List.of("药学"), "ACTIVE", List.of(pharmacy))));

            // 入队：主键服务端生成；排队时间取沈组 checkedInAt（+08:00 → UTC Instant）；写入幂等记录
            PharmacyQueueEntryView first = service.enqueue(keyEnqueue1, new PharmacyQueueEnqueueRequest(noLater));
            assertThat(first.id()).isNotBlank();
            assertThat(first.prescriptionNo()).isEqualTo(noLater);
            assertThat(first.patientId()).isEqualTo("88");
            assertThat(first.registrationId()).isEqualTo("1001");
            assertThat(first.queueState()).isEqualTo("WAITING");
            assertThat(first.checkInTime()).isEqualTo(Instant.parse("2026-12-21T08:10:00Z"));
            assertThat(first.queueNumber()).isPositive();

            PharmacyQueue stored = queueMapper.selectById(Long.valueOf(first.id()));
            assertThat(stored).isNotNull();
            assertThat(stored.getPatientId()).isEqualTo(88L);
            assertThat(stored.getRegistrationId()).isEqualTo(1001L);
            assertThat(stored.getQueueNumber()).isEqualTo(first.queueNumber());
            assertThat(stored.getQueueState()).isEqualTo("WAITING");
            assertThat(stored.getCheckInTime()).isEqualTo(Instant.parse("2026-12-21T08:10:00Z"));
            assertThat(stored.getCallTime()).isNull();

            assertThat(recordMapper.selectCount(Wrappers.<IdempotencyRecord>lambdaQuery()
                    .eq(IdempotencyRecord::getAction, "LI-WS-05")
                    .eq(IdempotencyRecord::getIdempotencyKey, keyEnqueue1))).isEqualTo(1L);

            // 相同 Idempotency-Key 重放：返回首次结果，不新增记录
            PharmacyQueueEntryView replay = service.enqueue(keyEnqueue1, new PharmacyQueueEnqueueRequest(noLater));
            assertThat(replay).isEqualTo(first);

            // 相同处方换新 Idempotency-Key：按 prescription_no 业务键幂等，不重排
            PharmacyQueueEntryView retry = service.enqueue(keyEnqueueRetry, new PharmacyQueueEnqueueRequest(noLater));
            assertThat(retry.id()).isEqualTo(first.id());
            assertThat(retry.queueNumber()).isEqualTo(first.queueNumber());
            assertThat(retry.checkInTime()).isEqualTo(first.checkInTime());
            assertThat(retry.queueState()).isEqualTo("WAITING");
            assertThat(queueMapper.selectCount(Wrappers.<PharmacyQueue>lambdaQuery()
                    .eq(PharmacyQueue::getPrescriptionNo, noLater))).isEqualTo(1L);

            // 第二张处方签到时间更早 → 排队序号更大但队列排在前面
            PharmacyQueueEntryView second = service.enqueue(keyEnqueue2, new PharmacyQueueEnqueueRequest(noEarlier));
            assertThat(second.id()).isNotBlank().isNotEqualTo(first.id());
            assertThat(second.queueNumber()).isEqualTo(first.queueNumber() + 1);
            assertThat(second.checkInTime()).isEqualTo(Instant.parse("2026-12-21T08:05:00Z"));

            List<PharmacyQueueEntryView> waiting = service.list("WAITING").items().stream()
                    .filter(item -> noLater.equals(item.prescriptionNo()) || noEarlier.equals(item.prescriptionNo()))
                    .toList();
            assertThat(waiting).extracting(PharmacyQueueEntryView::prescriptionNo)
                    .containsExactly(noEarlier, noLater);

            // 叫号：读取真实 pharmacist 表核验 doctor 41 在岗（科室 30），由余组目录端口确认岗位/科室
            PharmacyQueueEntryView called = service.call(keyCall, new PharmacyQueueCallRequest("41"));
            assertThat(called.id()).isEqualTo(second.id());
            assertThat(called.prescriptionNo()).isEqualTo(noEarlier);
            assertThat(called.queueState()).isEqualTo("CALLING");
            assertThat(called.pharmacistId()).isEqualTo("41");
            assertThat(called.callTime()).isNotNull();
            assertThat(called.checkInTime()).isEqualTo(Instant.parse("2026-12-21T08:05:00Z"));

            PharmacyQueue calledRow = queueMapper.selectById(Long.valueOf(second.id()));
            assertThat(calledRow.getQueueState()).isEqualTo("CALLING");
            assertThat(calledRow.getPharmacistId()).isEqualTo(41L);
            assertThat(calledRow.getCallTime()).isNotNull();

            // 同一 Idempotency-Key 重放不再把下一张处方叫走
            PharmacyQueueEntryView calledReplay = service.call(keyCall, new PharmacyQueueCallRequest("41"));
            assertThat(calledReplay).isEqualTo(called);
            PharmacyQueue stillWaiting = queueMapper.selectById(Long.valueOf(first.id()));
            assertThat(stillWaiting.getQueueState()).isEqualTo("WAITING");
            assertThat(stillWaiting.getCallTime()).isNull();

            assertThat(service.list("CALLING").items()).extracting(PharmacyQueueEntryView::id).contains(second.id());
            assertThat(service.list("WAITING").items()).extracting(PharmacyQueueEntryView::id)
                    .contains(first.id()).doesNotContain(second.id());
        } finally {
            queueMapper.delete(Wrappers.<PharmacyQueue>lambdaQuery()
                    .in(PharmacyQueue::getPrescriptionNo, List.of(noLater, noEarlier)));
            recordMapper.delete(Wrappers.<IdempotencyRecord>lambdaQuery()
                    .in(IdempotencyRecord::getIdempotencyKey, keys));
        }
    }

    private static PharmacyCheckInView checkIn(String no, String registrationId, String checkedInAt) {
        PharmacyCheckInView view = new PharmacyCheckInView();
        view.setPrescriptionNo(no);
        view.setRegistrationId(registrationId);
        view.setCheckInStatus("CHECKED_IN");
        view.setCheckedInAt(checkedInAt);
        view.setPharmacyStatus("CHECKED_IN");
        return view;
    }

    private static PrescriptionView prescription(String no, String patientId, String registrationId, String status) {
        PrescriptionView view = new PrescriptionView();
        view.setPrescriptionId("IT-" + no);
        view.setPrescriptionNo(no);
        view.setRegistrationId(registrationId);
        view.setPatientId(patientId);
        view.setDoctorId("10");
        view.setDepartmentId("5");
        view.setPharmacyStatus(status);
        return view;
    }
}
