package com.player.music.utils;

import com.player.music.entity.MusicEntity;

import java.util.List;

/**
 * VIP 歌曲的播放地址屏蔽（与 FastAPI 项目 music/utils/vip_mask.py 规则一致）。
 * <p>
 * 规则：
 * - 会员 -> 原样返回，localPlayUrl 是完整地址
 * - 非会员 + needVip=0（免费歌）-> 原样返回
 * - 非会员 + needVip=1（会员歌）-> localPlayUrl 换成 localPreviewUrl（试听地址），isPreview=true；
 *   试听地址为空时把 localPlayUrl 置 null，**完整地址绝不下发**
 */
public final class VipMaskUtils {

    private VipMaskUtils() {
    }

    /** 列表里是否有会员专享歌曲（没有就不用查会员表） */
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

    /** 按非会员口径屏蔽一组歌曲 */
    public static void mask(List<MusicEntity> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        for (MusicEntity m : list) {
            maskOne(m);
        }
    }

    /** 按非会员口径屏蔽单首歌 */
    public static void maskOne(MusicEntity m) {
        if (m == null || !Integer.valueOf(1).equals(m.getNeedVip())) {
            return;
        }
        String preview = m.getLocalPreviewUrl();
        m.setLocalPlayUrl(preview == null || preview.isEmpty() ? null : preview);
        m.setIsPreview(Boolean.TRUE);
    }
}
