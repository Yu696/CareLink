package org.carelink.yu.registration.mapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 排班与人员主数据的只读投影。
 * TODO 待杨/刘模块交付后，替换为 SCH-01 / BASE-04~07 组内 Java 方法。
 */
@Mapper
public interface ScheduleReadMapper {

    @Select("""
        <script>
        SELECT s.id AS schedule_id, s.week_plan_id, s.status AS schedule_status, p.status AS plan_status,
               s.doctor_id, u.real_name AS doctor_name, d.title AS doctor_title,
               s.department_id, dept.department_name, s.room_id, r.name AS room_name,
               s.shift_period_id, sp.name AS shift_period_name, s.work_date,
               s.registration_level_id, s.registration_level_name, s.registration_fee, s.start_time
        FROM schedule s
        JOIN week_plan p ON p.id = s.week_plan_id
        JOIN department dept ON dept.id = s.department_id
        JOIN doctor d ON d.id = s.doctor_id
        JOIN sys_user u ON u.id = d.user_id
        JOIN clinic_room r ON r.id = s.room_id
        JOIN shift_period sp ON sp.id = s.shift_period_id
        WHERE p.status = 'PUBLISHED' AND s.status = 'PUBLISHED'
          AND s.work_date &gt;= #{startDate}
          <if test="endDate != null">AND s.work_date &lt;= #{endDate}</if>
          <if test="departmentId != null">AND s.department_id = #{departmentId}</if>
          <if test="doctorId != null">AND s.doctor_id = #{doctorId}</if>
          <if test="registrationLevelId != null">AND s.registration_level_id = #{registrationLevelId}</if>
          <if test="availableOnly">
            AND EXISTS (SELECT 1 FROM schedule_slot a
                        WHERE a.schedule_id = s.id AND a.status = 'OPEN'
                          AND a.booked_count + a.held_count &lt; a.capacity
                          AND a.start_time &gt; #{now})
          </if>
          AND dept.status = 'ENABLED' AND dept.deleted = 0
          AND d.status = 'ACTIVE' AND d.deleted = 0
          AND u.status = 'ENABLED' AND u.deleted = 0
          AND EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role ro ON ro.id = ur.role_id
                      WHERE ur.user_id = d.user_id AND ro.role_code = 'DOCTOR' AND ro.status = 'ENABLED')
          AND EXISTS (SELECT 1 FROM doctor_department dd
                      WHERE dd.doctor_id = s.doctor_id AND dd.department_id = s.department_id
                        AND dd.status = 'ENABLED' AND dd.outpatient_enabled = 1)
        ORDER BY s.work_date ASC, s.start_time ASC, s.id ASC
        LIMIT #{limit} OFFSET #{offset}
        </script>
        """)
    List<ScheduleOfferRow> findOffers(@Param("departmentId") Long departmentId,
                                      @Param("doctorId") Long doctorId,
                                      @Param("startDate") LocalDate startDate,
                                      @Param("endDate") LocalDate endDate,
                                      @Param("registrationLevelId") Long registrationLevelId,
                                      @Param("availableOnly") boolean availableOnly,
                                      @Param("now") LocalDateTime now,
                                      @Param("offset") int offset,
                                      @Param("limit") int limit);

    @Select("""
        <script>
        SELECT COUNT(*)
        FROM schedule s
        JOIN week_plan p ON p.id = s.week_plan_id
        JOIN department dept ON dept.id = s.department_id
        JOIN doctor d ON d.id = s.doctor_id
        JOIN sys_user u ON u.id = d.user_id
        JOIN clinic_room r ON r.id = s.room_id
        JOIN shift_period sp ON sp.id = s.shift_period_id
        WHERE p.status = 'PUBLISHED' AND s.status = 'PUBLISHED'
          AND s.work_date &gt;= #{startDate}
          <if test="endDate != null">AND s.work_date &lt;= #{endDate}</if>
          <if test="departmentId != null">AND s.department_id = #{departmentId}</if>
          <if test="doctorId != null">AND s.doctor_id = #{doctorId}</if>
          <if test="registrationLevelId != null">AND s.registration_level_id = #{registrationLevelId}</if>
          <if test="availableOnly">
            AND EXISTS (SELECT 1 FROM schedule_slot a
                        WHERE a.schedule_id = s.id AND a.status = 'OPEN'
                          AND a.booked_count + a.held_count &lt; a.capacity
                          AND a.start_time &gt; #{now})
          </if>
          AND dept.status = 'ENABLED' AND dept.deleted = 0
          AND d.status = 'ACTIVE' AND d.deleted = 0
          AND u.status = 'ENABLED' AND u.deleted = 0
          AND EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role ro ON ro.id = ur.role_id
                      WHERE ur.user_id = d.user_id AND ro.role_code = 'DOCTOR' AND ro.status = 'ENABLED')
          AND EXISTS (SELECT 1 FROM doctor_department dd
                      WHERE dd.doctor_id = s.doctor_id AND dd.department_id = s.department_id
                        AND dd.status = 'ENABLED' AND dd.outpatient_enabled = 1)
        </script>
        """)
    long countOffers(@Param("departmentId") Long departmentId,
                     @Param("doctorId") Long doctorId,
                     @Param("startDate") LocalDate startDate,
                     @Param("endDate") LocalDate endDate,
                     @Param("registrationLevelId") Long registrationLevelId,
                     @Param("availableOnly") boolean availableOnly,
                     @Param("now") LocalDateTime now);

    @Select("""
        <script>
        SELECT t.id AS slot_id, t.schedule_id, t.start_time, t.end_time, t.capacity,
               t.booked_count, t.held_count, t.status, t.version
        FROM schedule_slot t
        WHERE t.schedule_id IN
          <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        ORDER BY t.schedule_id, t.start_time
        </script>
        """)
    List<ScheduleSlotRow> findSlotsByScheduleIds(@Param("ids") List<Long> ids);

    @Select("""
        SELECT t.id AS slot_id, t.schedule_id, t.start_time, t.end_time, t.capacity,
               t.booked_count, t.held_count, t.status, t.version
        FROM schedule_slot t
        WHERE t.id = #{slotId} AND t.schedule_id = #{scheduleId}
        """)
    ScheduleSlotRow findSlot(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId);

    @Select("""
        SELECT id AS slot_id, schedule_id, start_time, end_time, capacity,
               booked_count, held_count, status, version
        FROM schedule_slot WHERE id = #{slotId}
        """)
    ScheduleSlotRow findSlotById(long slotId);

    @Select("""
        SELECT s.id AS schedule_id, t.id AS slot_id, s.week_plan_id,
               p.status AS plan_status, s.status AS schedule_status, t.status AS slot_status,
               s.doctor_id, d.user_id AS doctor_user_id, u.real_name AS doctor_name, d.title AS doctor_title,
               s.department_id, dept.department_name, s.room_id, r.name AS room_name,
               s.shift_period_id, sp.name AS shift_period_name, s.work_date,
               t.start_time, t.end_time, t.capacity, t.booked_count, t.held_count,
               t.version AS slot_version, s.version AS schedule_version,
               s.registration_level_id, s.registration_level_name, s.registration_fee, s.slot_duration_minutes,
               (EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role ro ON ro.id = ur.role_id
                        WHERE ur.user_id = d.user_id AND ro.role_code = 'DOCTOR' AND ro.status = 'ENABLED')
                AND d.status = 'ACTIVE' AND d.deleted = 0
                AND u.status = 'ENABLED' AND u.deleted = 0
                AND dept.status = 'ENABLED' AND dept.deleted = 0
                AND EXISTS (SELECT 1 FROM doctor_department dd
                            WHERE dd.doctor_id = s.doctor_id AND dd.department_id = s.department_id
                              AND dd.status = 'ENABLED' AND dd.outpatient_enabled = 1)) AS outpatient_qualified
        FROM schedule s
        JOIN schedule_slot t ON t.schedule_id = s.id
        JOIN week_plan p ON p.id = s.week_plan_id
        JOIN department dept ON dept.id = s.department_id
        JOIN doctor d ON d.id = s.doctor_id
        JOIN sys_user u ON u.id = d.user_id
        JOIN clinic_room r ON r.id = s.room_id
        JOIN shift_period sp ON sp.id = s.shift_period_id
        WHERE s.id = #{scheduleId} AND t.id = #{slotId}
        """)
    SlotContextRow findSlotContext(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId);

    @Select("""
        SELECT s.id AS schedule_id, s.week_plan_id, s.status AS schedule_status, p.status AS plan_status,
               s.doctor_id, u.real_name AS doctor_name, d.title AS doctor_title,
               s.department_id, dept.department_name, s.room_id, r.name AS room_name,
               s.shift_period_id, sp.name AS shift_period_name, s.work_date,
               s.registration_level_id, s.registration_level_name, s.registration_fee, s.start_time,
               (EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role ro ON ro.id = ur.role_id
                        WHERE ur.user_id = d.user_id AND ro.role_code = 'DOCTOR' AND ro.status = 'ENABLED')
                AND d.status = 'ACTIVE' AND d.deleted = 0
                AND u.status = 'ENABLED' AND u.deleted = 0
                AND dept.status = 'ENABLED' AND dept.deleted = 0
                AND EXISTS (SELECT 1 FROM doctor_department dd
                            WHERE dd.doctor_id = s.doctor_id AND dd.department_id = s.department_id
                              AND dd.status = 'ENABLED' AND dd.outpatient_enabled = 1)) AS outpatient_qualified
        FROM schedule s
        JOIN week_plan p ON p.id = s.week_plan_id
        JOIN department dept ON dept.id = s.department_id
        JOIN doctor d ON d.id = s.doctor_id
        JOIN sys_user u ON u.id = d.user_id
        JOIN clinic_room r ON r.id = s.room_id
        JOIN shift_period sp ON sp.id = s.shift_period_id
        WHERE s.id = #{scheduleId}
        """)
    ScheduleOfferRow findScheduleById(long scheduleId);

    @Select("SELECT id FROM schedule WHERE id = #{scheduleId} FOR UPDATE")
    Long lockSchedule(long scheduleId);

    @Select("SELECT id FROM schedule_slot WHERE id = #{slotId} AND schedule_id = #{scheduleId} FOR UPDATE")
    Long lockSlot(@Param("scheduleId") long scheduleId, @Param("slotId") long slotId);

    @Select("""
        SELECT COUNT(*) FROM doctor d
        JOIN sys_user u ON u.id = d.user_id
        JOIN doctor_department dd ON dd.doctor_id = d.id
        JOIN department dept ON dept.id = dd.department_id
        WHERE d.id = #{doctorId} AND dd.department_id = #{departmentId}
          AND d.status = 'ACTIVE' AND d.deleted = 0
          AND u.status = 'ENABLED' AND u.deleted = 0
          AND dd.status = 'ENABLED' AND dd.outpatient_enabled = 1
          AND dept.status = 'ENABLED' AND dept.deleted = 0
          AND EXISTS (SELECT 1 FROM sys_user_role ur JOIN sys_role ro ON ro.id = ur.role_id
                      WHERE ur.user_id = d.user_id AND ro.role_code = 'DOCTOR' AND ro.status = 'ENABLED')
        """)
    int countOutpatientQualified(@Param("doctorId") long doctorId, @Param("departmentId") long departmentId);

    @Select("SELECT id FROM doctor WHERE user_id = #{userId} AND deleted = 0 LIMIT 1")
    Long findDoctorIdByUserId(long userId);

    @Select("SELECT id FROM schedule WHERE doctor_id = #{doctorId}")
    List<Long> findScheduleIdsByDoctor(long doctorId);
}
