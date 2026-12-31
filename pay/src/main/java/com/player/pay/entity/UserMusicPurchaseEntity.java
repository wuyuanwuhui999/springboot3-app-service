package com.player.pay.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 用户已购单曲（user_music_purchase）—— 权益表，一人一歌一条，永久有效。
 * <p>
 * 唯一键 uk_user_music(user_id, music_id)：重复支付时 INSERT IGNORE 不会多写。
 * 列表查询会 JOIN music / music_order 带出 songName / authorName / cover / payTime。
 */
@Data
@Schema(description = "用户已购单曲")
public class UserMusicPurchaseEntity {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "歌曲ID（music.id）")
    private Integer musicId;

    @Schema(description = "关联订单号（music_order.order_no）")
    private String orderNo;

    @Schema(description = "成交价快照（元）")
    private BigDecimal price;

    @Schema(description = "购买时间（永久有效）")
    private Date createTime;

    // ---------- 以下字段来自列表/详情的 JOIN 查询（非 user_music_purchase 列） ----------

    @Schema(description = "歌曲名（music 最新值，歌曲已删用订单快照兜底）")
    private String songName;

    @Schema(description = "歌手名")
    private String authorName;

    @Schema(description = "封面")
    private String cover;

    @Schema(description = "购买时间（列表展示用，同 createTime）")
    private Date payTime;
}
