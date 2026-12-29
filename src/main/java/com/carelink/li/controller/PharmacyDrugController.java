package com.carelink.li.controller;

import com.carelink.li.common.BizException;
import com.carelink.li.common.ErrorCode;
import com.carelink.li.common.Result;
import com.carelink.li.config.SiteApiAuthInterceptor;
import com.carelink.li.dto.DrugListResponse;
import com.carelink.li.dto.DrugStockInPage;
import com.carelink.li.dto.DrugStockInRequest;
import com.carelink.li.dto.DrugStockInView;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.DrugImportResult;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.SiteAuthDtos;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.service.DrugImportService;
import com.carelink.li.service.DrugService;
import com.carelink.li.service.DrugStockInService;
import com.carelink.li.service.PharmacistQualificationService;
import com.carelink.li.service.SiteAuthService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 药房工作站药品页使用的接口（PHARMACIST 登录会话，/api/li/v1 前缀）。
 * <p>复用 LI-DRUG-01～04 的业务实现，但不再让浏览器直接调用跨组内部路径 /internal/li/v1/drugs。
 * 批量导入是本组药房目录维护扩展，不属于跨组内部接口。</p>
 */
@RestController
@RequestMapping("/api/li/v1/pharmacy-drugs")
public class PharmacyDrugController {

    private final DrugService drugService;
    private final DrugImportService drugImportService;
    private final DrugStockInService drugStockInService;

    public PharmacyDrugController(DrugService drugService, DrugImportService drugImportService,
                                  DrugStockInService drugStockInService) {
        this.drugService = drugService;
        this.drugImportService = drugImportService;
        this.drugStockInService = drugStockInService;
    }

    /** LI-DRUG-01 药品列表。 */
    @GetMapping
    public Result<DrugListResponse> list(@RequestParam(required = false) String keyword) {
        return Result.ok(drugService.listDrugs(keyword));
    }

    /** LI-DRUG-02 单个药品。 */
    @GetMapping("/{drugId}")
    public Result<DrugView> get(@PathVariable String drugId) {
        return Result.ok(drugService.getDrug(drugId));
    }

    /** LI-DRUG-03 批量库存校验，只校验不锁定。 */
    @PostMapping("/stock-check")
    public Result<StockCheckResponse> stockCheck(@RequestBody(required = false) StockCheckRequest request) {
        return Result.ok(drugService.checkStock(request));
    }

    /** LI-DRUG-04 相互作用校验；知识不足返回 unchecked=true。 */
    @PostMapping("/interaction-check")
    public Result<InteractionCheckResponse> interactionCheck(
            @RequestBody(required = false) InteractionCheckRequest request) {
        return Result.ok(drugService.checkInteractions(request));
    }

    /**
     * 药房药品目录 Excel 批量导入。文件字段名 file；支持 .xlsx/.xls，最多 1000 行、5MB。
     * 文件级错误返回 400；行级校验失败返回 200 且 data.imported=false、data.errors 列出错误，不写入。
     */
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DrugImportResult> importExcel(
            @RequestParam(value = "file", required = false) MultipartFile file) {
        return Result.ok(drugImportService.importExcel(file));
    }

    /**
     * 单药补货（手工入库）：只增加当前库存并写补货记录，不涉及采购或供应商。
     * 操作人只取当前登录会话绑定的药师 doctorId；写接口必须带 Idempotency-Key。
     */
    @PostMapping("/{drugId}/stock-in")
    public Result<DrugStockInView> stockIn(
            @PathVariable String drugId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestAttribute(name = SiteApiAuthInterceptor.ACCOUNT_ATTRIBUTE, required = false)
            SiteAuthDtos.AccountView actor,
            @RequestBody(required = false) DrugStockInRequest request) {
        long operator = pharmacistActor(actor);
        return Result.ok(drugStockInService.stockIn(operator, actor.displayName(), idempotencyKey,
                drugId, request));
    }

    /**
     * 补货记录分页查询，可按 drugId 过滤；仅返回补货流水，不改变库存。
     */
    @GetMapping("/stock-ins")
    public Result<DrugStockInPage> stockIns(
            @RequestParam(value = "drugId", required = false) String drugId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(drugStockInService.list(drugId, page, size));
    }

    private static long pharmacistActor(SiteAuthDtos.AccountView actor) {
        if (actor == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "请先登录本站工作站账号");
        }
        if (!SiteAuthService.PHARMACY.equals(actor.site())
                || actor.roles() == null
                || !actor.roles().contains(SiteAuthService.ROLE_PHARMACIST)) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号没有药房药师岗位权限");
        }
        if (actor.doctorId() == null || actor.doctorId().isBlank()) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号未绑定药房药师档案");
        }
        long doctorId = PharmacistQualificationService.parseDoctorId(actor.doctorId());
        if (doctorId <= 0) {
            throw new BizException(ErrorCode.FORBIDDEN, "当前账号未绑定药房药师档案");
        }
        return doctorId;
    }
}
