package com.player.pay.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 单曲订单表（music_order）—— 与 vip_order 同风格，含歌曲与价格快照。
 * <p>
 * pay_status：0=待支付 1=已支付 2=已取消 3=已退款（本项目不支持退款，不会出现 3）
 */
@Data
@Schema(description = "单曲订单")
public class MusicOrderEntity {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "订单号（唯一：MO+yyyyMMddHHmmss+4位随机）")
    private String orderNo;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "歌曲ID（music.id）")
    private Integer musicId;

    @Schema(description = "歌曲名快照")
    private String songName;

    @Schema(description = "歌手名快照")
    private String authorName;

    @Schema(description = "封面快照")
    private String cover;

    @Schema(description = "支付金额快照（元）")
    private BigDecimal price;

    @Schema(description = "支付状态：0=待支付 1=已支付 2=已取消 3=已退款")
    private Integer payStatus;

    @Schema(description = "支付方式：alipay/wechat/mock")
    private String payType;

    @Schema(description = "支付时间")
    private Date payTime;

    @Schema(description = "第三方交易号")
    private String transactionId;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
