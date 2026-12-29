package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.ExamLine.Enqueue;
import com.carelink.li.mapper.ExamTriageMapper;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.mapper.ExamLineMapper.TriageOperator;
import com.carelink.li.mapper.ExamTriageMapper.OrderKey;
import com.carelink.li.mapper.ExamTriageMapper.Row;
import com.carelink.li.port.ExamWorkstationClient;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import static com.carelink.li.dto.ExamLine.id;

@Service
public class ExamTriageService {
    public record Item(String examRequestId, String itemName, String state, String equipmentName,
                       Integer queueNumber, Instant checkedInAt, String holdReason) {}
    public record Order(String patientId, String registrationId, String examOrderId, int completed,
                        List<Item> items) {}
    public record Page(List<Order> orders, boolean hasNext) {}
    public record Batch(String patientId, String registrationId, String examOrderId, List<String> requestIds) {}
    public record ResultItem(String examRequestId, String status, String equipmentId, String message) {}

    private final ExamTriageMapper mapper;
    private final ExamQueueService queue;
    private final ExamStationService station;
    private final ExamWorkstationClient client;
    private final IdempotencyService keys;
    private final ExamTriageAuth desk;
    private final ExamLineMapper line;

    public ExamTriageService(ExamTriageMapper mapper, ExamQueueService queue, ExamStationService station,
                             ExamWorkstationClient client, IdempotencyService keys,
                             ExamTriageAuth desk, ExamLineMapper line) {
        this.desk = desk;
        this.line = line;
        this.mapper = mapper;
        this.queue = queue;
        this.station = station;
        this.client = client;
        this.keys = keys;
    }

    public Page list(String auth, String patient, boolean pending, int page) {
        return pageFor(queue.viewer(auth).departmentId(), patient, pending, page);
    }

    private Page pageFor(Long dept, String patient, boolean pending, int page) {
        if (page < 1) throw new BizException(ErrorCode.INVALID);
        var orders = mapper.orders(dept, patient == null ? null : id(patient), pending, (page - 1L) * 8);
        var result = new ArrayList<Order>();
        for (var order : orders.stream().limit(8).toList()) {
            var items = mapper.items(dept, order).stream().map(row -> describe(row, order, pending)).toList();
            if (items.isEmpty()) continue;
            int done = (int) items.stream().filter(item -> "DONE".equals(item.state())).count();
            result.add(new Order(Long.toString(order.patientId()), Long.toString(order.registrationId()),
                    Long.toString(order.examOrderId()), done, items));
        }
        return new Page(result, orders.size() > 8);
    }

    private Item describe(Row row, OrderKey order, boolean verify) {
        Instant signed = row.checkInTime();
        String state = row.queueState() == null ? row.examState() : row.queueState();
        if (row.holdReason() != null) state = "HOLD";
        else if ("PAID".equals(row.examState())) {
            state = "UNVERIFIED";
            if (verify) {
                try {
                    signed = client.signedAt(row.examRequestId(), order.registrationId()).orElse(null);
                    state = signed == null ? "UNSIGNED" : "READY";
                } catch (BizException ex) {
                    state = "UNKNOWN";
                }
            }
        } else if ("CHECKED_IN".equals(row.examState())) state = "READY";
        return new Item(Long.toString(row.examRequestId()), row.itemName(), state, row.equipmentName(),
                row.queueNumber(), signed, row.holdReason());
    }

    // 仅处理用户确认的快照子集。每项沿用原工作站的签到核验、授权与独立事务。
    public List<ResultItem> dispatch(String auth, String key, Batch batch) {
        var staff = queue.operator(auth, key);
        return process(auth, key, batch, staff.departmentId(), staff.doctorId());
    }

    List<ResultItem> deskDispatch(String auth, String key, Batch batch) {
        var doctor = desk.require(auth);
        return process(auth, key, batch, null, doctor.doctorId());
    }

    private List<ResultItem> process(String auth, String key, Batch batch, Long dept, long actor) {
        if (batch == null || batch.requestIds() == null || batch.requestIds().isEmpty())
            throw new BizException(ErrorCode.INVALID);
        var order = new OrderKey(id(batch.patientId()), id(batch.registrationId()), id(batch.examOrderId()));
        var rows = mapper.items(dept, order);
        var selected = new HashSet<Long>();
        for (String raw : batch.requestIds()) selected.add(id(raw));
        if (selected.size() != batch.requestIds().size()) throw new BizException(ErrorCode.INVALID);
        var tasks = rows.stream().filter(r -> selected.contains(r.examRequestId())).toList();
        if (tasks.size() != selected.size()) throw new BizException(ErrorCode.FORBIDDEN);
        boolean hold = rows.stream().anyMatch(r -> r.holdReason() != null);
        var results = new ArrayList<ResultItem>();
        for (Row task : tasks) {
            String request = Long.toString(task.examRequestId());
            if (hold || !Set.of("PAID","CHECKED_IN").contains(task.examState())) {
                results.add(new ResultItem(request, "SKIPPED", null, hold ? "总单存在待核实撤销" : "已处理，请刷新"));
                continue;
            }
            String itemKey = keys.hash(List.of("triage", actor, key, order.examOrderId(), request));
            if (dept == null && desk.require(auth).doctorId() != actor) throw new BizException(ErrorCode.FORBIDDEN);
            try {
                var body = new Enqueue(batch.registrationId(), request);
                ExamStationService.Outcome outcome;
                if (dept != null) {
                    outcome = station.arrival(auth, itemKey, body);
                } else {
                    Long department = line.department(task.examRequestId());
                    if (department == null) throw new BizException(ErrorCode.FORBIDDEN);
                    var operator = new TriageOperator(task.examRequestId(), department, actor);
                    outcome = ExamDispatchScope.forItem(operator, () -> station.arrival(auth, itemKey, body));
                }
                results.add(new ResultItem(request, outcome.status(), outcome.equipmentId(), outcome.reason()));
                hold = Set.of("REQUEST_CANCEL","MANUAL_REVIEW").contains(outcome.status());
            } catch (BizException ex) {
                results.add(new ResultItem(request, "FAILED", null, ex.getMessage()));
            }
        }
        return results;
    }
}
