package com.bonbon.backend.engagement.support.controller;

import java.util.List;

import com.bonbon.backend.engagement.support.dto.ReportReasonDtos;
import com.bonbon.backend.engagement.support.services.ReportReasonService;
import com.bonbon.backend.shared.openapi.ApiError;
import com.bonbon.backend.shared.openapi.ApiTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The admins keep the list of report reasons. */
@Tag(name = ApiTags.ADMIN_REPORTS)
@RestController
@RequestMapping("/api/report-reasons")
@PreAuthorize("hasAuthority('report:decide')")
class ReportReasonController {

    private final ReportReasonService reasons;

    ReportReasonController(ReportReasonService reasons) {
        this.reasons = reasons;
    }

    @Operation(operationId = "listReportReasons", summary = "Danh sách lý do báo cáo", description = "Mọi lý do, cả lý do đã tắt, theo thứ tự hiển thị. Lý do Khác (`OTHER`) không nằm trong danh sách: luôn hiện cuối cùng và cần ghi chú.")
    @GetMapping
    List<ReportReasonDtos.Reason> list() {
        return reasons.all();
    }

    @Operation(operationId = "createReportReason", summary = "Thêm lý do báo cáo", description = "Áp dụng cho các loại nội dung đã chọn; không cho thứ tự thì xếp cuối.")
    @ApiError(status = 409, code = "REASON_EXISTS", when = "Đã có lý do với mã này.")
    @ApiError(status = 400, code = "RESERVED_CODE", when = "Mã `OTHER` dành cho lý do Khác.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ReportReasonDtos.Reason create(@Valid @RequestBody ReportReasonDtos.Create request) {
        return reasons.create(request);
    }

    @Operation(operationId = "updateReportReason", summary = "Sửa lý do báo cáo", description = "Đổi tên, loại nội dung, thứ tự, hoặc tắt/bật. Không xoá được: lý do đã tắt vẫn hiện đúng trên các báo cáo cũ.")
    @ApiError(status = 404, code = "REASON_NOT_FOUND", when = "Không có lý do với mã này.")
    @PutMapping("/{code}")
    ReportReasonDtos.Reason update(@PathVariable String code, @Valid @RequestBody ReportReasonDtos.Update request) {
        return reasons.update(code, request);
    }
}
