package com.player.music.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 音乐会员套餐表（music_vip_package）
 * <p>
 * 字段驼峰映射由 MyBatis 的 mapUnderscoreToCamelCase 自动完成。
 */
@Data
@Schema(description = "会员套餐")
public class MusicVipPackageEntity {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "套餐名称（月度套餐/季度套餐/年度套餐…）")
    private String name;

    @Schema(description = "套餐类型：duration=时长套餐 forever=永久")
    private String packageType;

    @Schema(description = "现价（元）")
    private BigDecimal price;

    @Schema(description = "原价（划线价）")
    private BigDecimal originalPrice;

    @Schema(description = "有效天数（forever 为 0）")
    private Integer durationDays;

    @Schema(description = "套餐说明")
    private String description;

    @Schema(description = "权益说明（JSON 数组字符串；接口层已解析成数组，这里保留原始字符串）")
    private String benefit;

    @Schema(description = "是否推荐：1=推荐 0=否")
    private Integer isRecommend;

    @Schema(description = "排序，越小越靠前")
    private Integer sort;

    @Schema(description = "状态：1=上架 0=下架")
    private Integer status;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
