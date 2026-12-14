package com.player.music.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Date;

/**
 * 用户会员表（music_user_vip）
 * <p>
 * 一人一条，是否会员只看 expire_time &gt; now()（is_forever=1 时永久有效）。
 */
@Data
@Schema(description = "用户会员信息")
public class MusicUserVipEntity {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "会员等级（预留）")
    private Integer vipLevel;

    @Schema(description = "本段会员起始时间")
    private Date startTime;

    @Schema(description = "会员到期时间")
    private Date expireTime;

    @Schema(description = "是否永久会员：1=是 0=否")
    private Integer isForever;

    @Schema(description = "最近一次套餐ID")
    private Integer lastPackageId;

    @Schema(description = "最近一次订单号")
    private String lastOrderNo;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
