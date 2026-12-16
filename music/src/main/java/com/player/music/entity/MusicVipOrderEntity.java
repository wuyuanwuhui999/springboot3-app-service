package com.player.music.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 音乐会员订单表（music_vip_order）
 * <p>
 * pay_status：0=待支付 1=已支付 2=已取消 3=已退款（本项目不支持退款，不会出现 3）
 */
@Data
@Schema(description = "会员订单")
public class MusicVipOrderEntity {

    @Schema(description = "主键")
    private Integer id;

    @Schema(description = "订单号（唯一）")
    private String orderNo;

    @Schema(description = "用户ID")
    private String userId;

    @Schema(description = "套餐ID")
    private Integer packageId;

    @Schema(description = "套餐名称快照")
    private String packageName;

    @Schema(description = "支付金额快照（元）")
    private BigDecimal price;

    @Schema(description = "本单增加的会员天数快照")
    private Integer durationDays;

    @Schema(description = "支付状态：0=待支付 1=已支付 2=已取消 3=已退款")
    private Integer payStatus;

    @Schema(description = "支付方式：alipay/wechat/mock")
    private String payType;

    @Schema(description = "支付时间")
    private Date payTime;

    @Schema(description = "第三方交易号")
    private String transactionId;

    @Schema(description = "本单产生的会员起始时间")
    private Date vipStartTime;

    @Schema(description = "本单生效后的会员到期时间")
    private Date vipExpireTime;

    @Schema(description = "创建时间")
    private Date createTime;

    @Schema(description = "更新时间")
    private Date updateTime;
}
