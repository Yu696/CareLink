package com.carelink.li.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.carelink.li.common.*;
import com.carelink.li.mapper.ExamDeskMapper;
import com.carelink.li.mapper.ExamDeskMapper.*;
import com.carelink.li.mapper.ExamLineMapper;
import com.carelink.li.port.ExamWorkstationClient;
import com.carelink.li.service.ExamTriageService.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

import static com.carelink.li.dto.ExamLine.id;

@Service
public class ExamDeskService {
    private final ExamDeskMapper db;
    private final ExamLineMapper line;
    private final ExamTriageAuth access;
    private final ExamTriageService triage;
    private final ExamWorkstationClient client;
    private final DiagnosisAdviceService diagnosis;
    private final TransactionTemplate tx;
    private long cursor;

    public ExamDeskService(ExamDeskMapper db, ExamLineMapper line, ExamTriageAuth access,
                           ExamTriageService triage, ExamWorkstationClient client,
                           DiagnosisAdviceService diagnosis, PlatformTransactionManager manager) {
        this.db = db;
        this.line = line;
        this.access = access;
        this.triage = triage;
        this.client = client;
        this.diagnosis = diagnosis;
        this.tx = new TransactionTemplate(manager);
    }

    public record ItemView(String examRequestId, String itemName, String state, String equipmentName,
                           Integer queueNumber, Instant checkedInAt, String holdReason, String result, String doctor, Instant finishTime) {}
    public record View(String ticket, String patientId, String registrationId, String examOrderId,
                       String payOrderNo, LocalDate date, int number, Instant signed, String status,
                       String submission, long version, List<ItemView> items, int completed, boolean canSubmit) {}
    public record Board(List<View> orders, boolean hasNext, Counts counts) {}
    public record Sync(int checked, int errors, boolean more) {}
    private record Arrival(Bill bill, List<Part> parts, Instant time) {}

    // 轮询分批扫描未登记的总单，游标只用于公平轮转；唯一约束和短事务负责并发去重。
    public Sync sync(String auth) {
        access.require(auth);
        return scan();
    }

    public synchronized Sync scan() {
        db.reconcile();
        var bills = db.candidates(cursor);
        int errors = 0;
        var arrivals = new ArrayList<Arrival>();
        for (var bill : bills) {
            cursor = bill.examOrderId();
            try {
                var parts = db.parts(bill);
                var time = signed(bill, parts);
                if (time != null) arrivals.add(new Arrival(bill, parts, time));
            } catch (BizException ex) {
                errors++;
            }
        }
        if (bills.size() < 24) cursor = 0;
        arrivals.sort(Comparator.comparing(Arrival::time));
        for (var arrival : arrivals) {
            tx.executeWithoutResult(status -> {
                if (line.lockNumberSource() == null) throw conflict();
                var b = arrival.bill();
                if (db.registered(b) > 0 || !arrival.parts().equals(db.parts(b))) return;
                LocalDate day = arrival.time().atZone(ZoneId.of("Asia/Shanghai")).toLocalDate();
                long pending = arrival.parts().stream().filter(Part::ready).count();
                String state = pending == 0 ? "ASSIGNED" : pending == arrival.parts().size() ? "WAITING" : "PARTIAL";
                db.insert(new Entry(IdWorker.getId(), b.patientId(), b.registrationId(), b.examOrderId(),
                        b.payOrderNo(), day, db.next(day), arrival.time(), state, "NOT_SUBMITTED", 0));
            });
        }
        return new Sync(bills.size(), errors, cursor != 0);
    }

    Instant signed(Bill bill, List<Part> parts) {
        Instant last = null;
        for (var part : parts) {
            Instant time = "PAID".equals(part.examState())
                    ? client.signedAt(part.examRequestId(), bill.registrationId()).orElse(null)
                    : part.checkInTime();
            if (time == null) return null;
            if (last == null || last.isBefore(time)) last = time;
        }
        return last;
    }

    public Board page(String auth, String patient, String pay, String submission, boolean pending, int page) {
        access.require(auth);
        if (page < 1 || (pay != null && pay.length() > 32)) throw new BizException(ErrorCode.INVALID);
        if (submission != null && !Set.of("NOT_SUBMITTED","SUBMITTING","FAILED","SUBMITTED").contains(submission))
            throw new BizException(ErrorCode.INVALID);
        var entries = db.page(patient == null ? null : id(patient), pay, submission, pending, (page - 1L) * 8);
        var views = new ArrayList<View>();
        for (var row : entries.stream().limit(8).toList()) {
            var parts = db.parts(row.bill());
            if (parts.isEmpty()) continue;
            var items = parts.stream().map(p -> new ItemView(Long.toString(p.examRequestId()), p.itemName(),
                    p.holdReason() != null ? "HOLD" : p.ready() ? "READY" :
                    p.queueState() == null ? p.examState() : p.queueState(), p.equipmentName(), p.queueNumber(),
                    p.checkInTime(), p.holdReason(), pending ? null : p.examResult(), p.executor(), p.finishTime())).toList();
            views.add(new View(""+row.id(), ""+row.patientId(), ""+row.registrationId(), ""+row.examOrderId(),
                    row.payOrderNo(), row.queueDate(), row.queueNumber(), row.checkInTime(), row.triageStatus(),
                    row.submitStatus(), row.version(), items, (int) parts.stream().filter(p -> "DONE".equals(p.examState())).count(),
                    canSubmit(row,parts)));
        }
        return new Board(views, entries.size()>8, db.counts(LocalDate.now(ZoneId.of("Asia/Shanghai"))));
    }

    private Entry current(String ticket, long version) {
        var row = db.entry(id(ticket));
        if (row == null) throw new BizException(ErrorCode.NOT_FOUND);
        if (row.version()!=version || "CANCELLED".equals(row.triageStatus())) throw conflict();
        return row;
    }

    public List<ResultItem> dispatch(String auth,String ticket,long version) {
        var actor = access.require(auth);
        var row = current(ticket,version);
        var parts = db.parts(row.bill());
        var selected = parts.stream().filter(Part::ready).map(p -> ""+p.examRequestId()).toList();
        if (selected.isEmpty() || parts.stream().anyMatch(p -> p.holdReason()!=null)
                || signed(row.bill(), parts)==null || db.claim(row,actor.doctorId()) != 1) throw conflict();
        try {
            var batch = new Batch(""+row.patientId(),""+row.registrationId(),""+row.examOrderId(),selected);
            return triage.deskDispatch(auth, "desk-" + ticket, batch);
        } finally {
            var current = db.parts(row.bill());
            String state = current.isEmpty() ? "CANCELLED" :
                    current.stream().anyMatch(Part::ready) ? "PARTIAL" : "ASSIGNED";
            if (db.finish(row,state)!=1) throw conflict();
        }
    }

    static boolean canSubmit(Entry row, List<Part> parts) {
        return "ASSIGNED".equals(row.triageStatus()) && Set.of("NOT_SUBMITTED","FAILED").contains(row.submitStatus())
                && !parts.isEmpty() && parts.stream().allMatch(p -> p.complete() && p.holdReason()==null);
    }

    private static final String SUBMISSION = ExamDeskService.class.getName()+".submission";
    private record Submission(long order) {}
    static boolean submitting(HttpServletRequest request, long order) {
        return request.getAttribute(SUBMISSION) instanceof Submission submission && submission.order()==order;
    }

    public String submit(String auth,String ticket,long version,HttpServletRequest request) {
        var actor = access.require(auth);
        var row = current(ticket,version);
        if (!canSubmit(row,db.parts(row.bill())) || db.submit(row,actor.doctorId())!=1) throw conflict();
        String state = "FAILED";
        try {
            request.setAttribute(SUBMISSION,new Submission(row.examOrderId()));
            var advice = diagnosis.getOrGenerate(""+row.examOrderId());
            if (advice != null && "READY".equals(advice.status()) && (""+row.examOrderId()).equals(advice.examOrderId()))
                state = "SUBMITTED";
            return state;
        } finally {
            request.removeAttribute(SUBMISSION);
            if (db.submitted(row,state)!=1) throw conflict();
        }
    }

    private static BizException conflict() {
        return new BizException(ErrorCode.CONFLICT,"检查单状态已变化或条件未满足，请刷新核实");
    }
}
