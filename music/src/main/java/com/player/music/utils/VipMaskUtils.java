package com.player.music.utils;

import com.player.music.entity.MusicEntity;

import java.util.List;
import java.util.Set;

/**
 * VIP 歌曲的播放地址屏蔽（与 FastAPI 项目 music/utils/vip_mask.py 规则一致）—— B 方案 + 单曲购买。
 * <p>
 * 规则（localPlayUrl 只在「当前用户有权播完整版」时才有值）：
 * - 会员 -> 原样返回，localPlayUrl 是完整地址
 * - 已购买该单曲（musicId ∈ purchasedIds）-> 原样返回（单曲购买永久有效）
 * - needVip=0（免费歌）-> 原样返回
 * - 其余（非会员、未购买、needVip=1）-> localPlayUrl 置 null，isPreview=true；
 *   试听地址由 localPreviewUrl 字段给出（前端发现 localPlayUrl 为空就播试听并提示购买），**完整地址绝不下发**
 */
public final class VipMaskUtils {

    private VipMaskUtils() {
    }

    /** 列表里是否有会员专享歌曲（没有就不用查会员表 / 已购表） */
    public static boolean hasAnyVip(List<MusicEntity> list) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        for (MusicEntity m : list) {
            if (m != null && Integer.valueOf(1).equals(m.getNeedVip())) {
                return true;
            }
        }
        return false;
    }

    /** 按非会员口径屏蔽一组歌曲（没有已购单曲时用） */
    public static void mask(List<MusicEntity> list) {
        mask(list, null);
    }

    /** 按「非会员 + 已购单曲」屏蔽一组歌曲：purchasedIds 里的歌曲放行（永久可播） */
    public static void mask(List<MusicEntity> list, Set<Integer> purchasedIds) {
        if (list == null || list.isEmpty()) {
            return;
        }
        for (MusicEntity m : list) {
            maskOne(m, purchasedIds);
        }
    }

    /** 按非会员口径屏蔽单首歌（没有已购单曲时用） */
    public static void maskOne(MusicEntity m) {
        maskOne(m, null);
    }

    /** 按「非会员 + 已购单曲」屏蔽单首歌：已购买的歌曲放行 */
    public static void maskOne(MusicEntity m, Set<Integer> purchasedIds) {
        if (m == null || !Integer.valueOf(1).equals(m.getNeedVip())) {
            return;
        }
        if (purchasedIds != null && m.getId() != null && purchasedIds.contains(m.getId().intValue())) {
            return; // 已购买该单曲：永久可播完整版
        }
        m.setLocalPlayUrl(null);
        m.setIsPreview(Boolean.TRUE);
    }
}
