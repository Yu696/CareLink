package com.carelink.li.service;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.dto.OutpatientPrescriptionView;
import com.carelink.li.dto.ref.DoctorBriefView;
import com.carelink.li.dto.ref.PrescriptionItemView;
import com.carelink.li.dto.ref.PrescriptionView;
import com.carelink.li.port.PrescriptionQueryPort;
import com.carelink.li.port.StaffDirectoryPort;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 药房工作站读取沈组门诊医生已保存的处方内容。
 * <p>处方和药品明细只来自 SH-RX-06，不在本组保存或伪造；
 * 开方医生/科室名称尝试通过余组人员目录补全，失败时仅显示原始 ID，不影响处方明细展示。</p>
 */
@Service
public class PharmacyPrescriptionService {

    private final PrescriptionQueryPort prescriptionQueryPort;
    private final StaffDirectoryPort staffDirectoryPort;

    public PharmacyPrescriptionService(PrescriptionQueryPort prescriptionQueryPort,
                                       StaffDirectoryPort staffDirectoryPort) {
        this.prescriptionQueryPort = prescriptionQueryPort;
        this.staffDirectoryPort = staffDirectoryPort;
    }

    public OutpatientPrescriptionView get(String rawPrescriptionNo) {
        String prescriptionNo = PharmacyRules.requirePrescriptionNo(rawPrescriptionNo);
        PrescriptionView prescription = prescriptionQueryPort.getPrescription(prescriptionNo);
        if (prescription == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "处方不存在: " + prescriptionNo);
        }
        if (prescription.getPrescriptionNo() != null
                && !prescriptionNo.equals(prescription.getPrescriptionNo())) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沈组处方响应的处方号与请求不一致");
        }

        List<OutpatientPrescriptionView.Item> items = new ArrayList<OutpatientPrescriptionView.Item>();
        if (prescription.getItems() != null) {
            for (PrescriptionItemView item : prescription.getItems()) {
                if (item == null) continue;
                items.add(new OutpatientPrescriptionView.Item(
                        item.getPrescriptionItemId(), item.getDrugId(), item.getDrugName(),
                        item.getDrugUsage(), item.getDrugNumber(), item.getDrugPrice(), item.getAmount()));
            }
        }

        String doctorId = PharmacyRules.trimToNull(prescription.getDoctorId());
        String departmentId = PharmacyRules.trimToNull(prescription.getDepartmentId());
        DoctorDisplay doctor = resolveDoctor(doctorId, departmentId);
        return new OutpatientPrescriptionView(prescriptionNo, doctorId, doctor.name(),
                departmentId, doctor.departmentName(), PharmacyRules.trimToNull(prescription.getDiagnosis()),
                PharmacyRules.trimToNull(prescription.getPharmacyStatus()), items);
    }

    private DoctorDisplay resolveDoctor(String doctorId, String departmentId) {
        if (doctorId == null) {
            return new DoctorDisplay(null, null);
        }
        try {
            Optional<DoctorBriefView> found = staffDirectoryPort.findDoctor(doctorId, null, null);
            if (found == null || found.isEmpty()) {
                return new DoctorDisplay(null, null);
            }
            DoctorBriefView doctor = found.get();
            String name = PharmacyRules.trimToNull(doctor.doctorName());
            String departmentName = null;
            if (departmentId != null && doctor.departments() != null) {
                for (DoctorBriefView.Department department : doctor.departments()) {
                    if (department != null && departmentId.equals(department.departmentId())) {
                        departmentName = PharmacyRules.trimToNull(department.departmentName());
                        break;
                    }
                }
            }
            return new DoctorDisplay(name, departmentName);
        } catch (BizException ignored) {
            // 名称补全只是展示增强，不能阻断处方明细读取。
            return new DoctorDisplay(null, null);
        }
    }

    private record DoctorDisplay(String name, String departmentName) {
    }
}
