package org.carelink.yu.schedule.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.carelink.common.BaseEntity;
import org.carelink.yu.schedule.support.JsonNodeTypeHandler;
import org.carelink.yu.schedule.enums.ImportFileType;
import org.carelink.yu.schedule.enums.ImportStatus;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** SCH-E08 排班导入 · import_record */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "import_record", autoResultMap = true)
public class ImportRecord extends BaseEntity {

    @TableField("week_plan_id")
    private Long weekPlanId;

    @TableField("week_plan_version")
    private Integer weekPlanVersion;

    @TableField("file_name")
    private String fileName;

    @TableField("file_url")
    private String fileUrl;

    @TableField("file_type")
    private ImportFileType fileType;

    @TableField("total_rows")
    private Integer totalRows;

    @TableField("success_rows")
    private Integer successRows;

    @TableField("failed_rows")
    private Integer failedRows;

    @TableField(value = "error_detail", typeHandler = JsonNodeTypeHandler.class)
    private JsonNode errorDetail;

    @TableField("status")
    private ImportStatus status;

    @TableField("created_by")
    private Long createdBy;
}
