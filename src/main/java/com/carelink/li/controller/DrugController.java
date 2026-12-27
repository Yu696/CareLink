package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.dto.DrugListResponse;
import com.carelink.li.dto.DrugView;
import com.carelink.li.dto.InteractionCheckRequest;
import com.carelink.li.dto.InteractionCheckResponse;
import com.carelink.li.dto.StockCheckRequest;
import com.carelink.li.dto.StockCheckResponse;
import com.carelink.li.service.DrugService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 李组对内药品接口（LI-DRUG-01 ~ LI-DRUG-04），供沈组开方前查询及药房内部复用。
 */
@RestController
@RequestMapping("/internal/li/v1/drugs")
public class DrugController {

    private final DrugService drugService;

    public DrugController(DrugService drugService) {
        this.drugService = drugService;
    }

    /** LI-DRUG-01 药品列表，keyword 可选。 */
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

    /** LI-DRUG-04 相互作用校验，知识不足返回 unchecked=true。 */
    @PostMapping("/interaction-check")
    public Result<InteractionCheckResponse> interactionCheck(
            @RequestBody(required = false) InteractionCheckRequest request) {
        return Result.ok(drugService.checkInteractions(request));
    }
}
