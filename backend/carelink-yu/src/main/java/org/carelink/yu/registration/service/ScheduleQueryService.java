package org.carelink.yu.registration.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.carelink.common.BusinessException;
import org.carelink.common.ErrorCode;
import org.carelink.common.PageResult;
import org.carelink.yu.registration.dto.OfferFilter;
import org.carelink.yu.registration.dto.OfferView;
import org.carelink.yu.registration.dto.SlotView;
import org.carelink.yu.registration.mapper.ScheduleOfferRow;
import org.carelink.yu.registration.mapper.ScheduleReadMapper;
import org.carelink.yu.registration.mapper.ScheduleSlotRow;
import org.springframework.stereotype.Service;

/** REG-01 listOffers(filter, actor) 与 R009 / R010。 */
@Service
@RequiredArgsConstructor
public class ScheduleQueryService {
    private static final ZoneId HOSPITAL_ZONE = ZoneId.of("Asia/Shanghai");

    private final ScheduleReadMapper schedules;

    public PageResult<OfferView> listOffers(OfferFilter filter, Long actor) {
        LocalDate startDate = filter.startDate() == null ? LocalDate.now(HOSPITAL_ZONE) : filter.startDate();
        LocalDate endDate = filter.endDate();
        if (endDate != null && endDate.isBefore(startDate)) {
            throw new BusinessException(ErrorCode.REG_INVALID, "结束日期不能早于开始日期");
        }
        int page = filter.page() == null ? 1 : filter.page();
        int size = filter.size() == null ? 20 : filter.size();
        validatePaging(page, size);
        boolean availableOnly = Boolean.TRUE.equals(filter.availableOnly());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        long total = schedules.countOffers(filter.departmentId(), filter.doctorId(), startDate, endDate,
                filter.registrationLevelId(), availableOnly, now);
        if (total == 0) return new PageResult<>(List.of(), page, size, 0);

        int offset = (page - 1) * size;
        List<ScheduleOfferRow> rows = schedules.findOffers(filter.departmentId(), filter.doctorId(),
                startDate, endDate, filter.registrationLevelId(), availableOnly, now, offset, size);
        if (rows.isEmpty()) return new PageResult<>(List.of(), page, size, total);

        List<Long> ids = rows.stream().map(ScheduleOfferRow::getScheduleId).toList();
        Map<Long, List<ScheduleSlotRow>> slotsBySchedule = new LinkedHashMap<>();
        for (var slot : schedules.findSlotsByScheduleIds(ids)) {
            slotsBySchedule.computeIfAbsent(slot.getScheduleId(), k -> new ArrayList<>()).add(slot);
        }
        List<OfferView> items = new ArrayList<>();
        for (var row : rows) {
            List<SlotView> slots = toSlotViews(row, slotsBySchedule.getOrDefault(row.getScheduleId(), List.of()),
                    availableOnly, now);
            if (availableOnly && slots.isEmpty()) continue;
            items.add(toOffer(row, slots));
        }
        return new PageResult<>(items, page, size, total);
    }

    public OfferView getOffer(Long scheduleId) {
        ScheduleOfferRow row = schedules.findScheduleById(scheduleId);
        if (row == null || !"PUBLISHED".equals(row.getScheduleStatus())
                || !"PUBLISHED".equals(row.getPlanStatus())
                || !Boolean.TRUE.equals(row.getOutpatientQualified())) {
            throw new BusinessException(ErrorCode.SCHEDULE_NOT_FOUND);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<ScheduleSlotRow> slots = schedules.findSlotsByScheduleIds(List.of(scheduleId));
        return toOffer(row, toSlotViews(row, slots, false, now));
    }

    private List<SlotView> toSlotViews(ScheduleOfferRow row, List<ScheduleSlotRow> rows,
                                       boolean availableOnly, LocalDateTime now) {
        boolean schedulePublished = "PUBLISHED".equals(row.getScheduleStatus())
                && "PUBLISHED".equals(row.getPlanStatus());
        List<SlotView> result = new ArrayList<>();
        for (var slot : rows) {
            int remaining = Math.max(0, slot.getCapacity() - slot.getBookedCount() - slot.getHeldCount());
            boolean available = schedulePublished && "OPEN".equals(slot.getStatus())
                    && slot.getStartTime().isAfter(now) && remaining > 0;
            if (availableOnly && !available) continue;
            result.add(new SlotView(slot.getSlotId(), instant(slot.getStartTime()), instant(slot.getEndTime()),
                    remaining, available));
        }
        return result;
    }

    private OfferView toOffer(ScheduleOfferRow row, List<SlotView> slots) {
        return new OfferView(row.getScheduleId(), row.getDepartmentId(), row.getDepartmentName(),
                row.getDoctorId(), row.getDoctorName(), row.getDoctorTitle(), row.getRoomName(),
                row.getWorkDate(), row.getShiftPeriodId(), row.getShiftPeriodName(),
                row.getRegistrationLevelId(), row.getRegistrationLevelName(),
                row.getRegistrationFee(), slots);
    }

    private static void validatePaging(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(ErrorCode.REG_INVALID);
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
