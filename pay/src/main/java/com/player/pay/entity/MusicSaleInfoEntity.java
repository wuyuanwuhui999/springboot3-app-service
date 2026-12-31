package com.player.pay.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 歌曲售卖信息（只读 music 表：歌名 / 歌手 / 封面 / 是否会员专享 / 单曲价格）。
 * <p>
 * pay 模块不引入 music 模块的实体，用这个轻量实体承接 getMusicSaleInfo 查询结果。
 */
@Data
@Schema(description = "歌曲售卖信息")
public class MusicSaleInfoEntity {

    @Schema(description = "歌曲ID")
    private Integer id;

    @Schema(description = "歌曲名")
    private String songName;

    @Schema(description = "歌手名")
    private String authorName;

    @Schema(description = "封面")
    private String cover;

    @Schema(description = "是否会员专享：1=会员专享 0=免费")
    private Integer needVip;

    @Schema(description = "单曲价格（元）；0=不单卖")
    private BigDecimal price;
}
