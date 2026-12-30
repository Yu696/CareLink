package com.carelink.li.port;

import com.carelink.li.dto.ref.PharmacyCheckInPage;

/**
 * 沈组药房签到列表端口（补充查询）。
 * <p>李组页面据此直接选择待入队处方，不再要求药师复制粘贴处方号。
 * 列表只包含已签到且尚未审方的处方，按签到时间升序；具体过滤参数在适配器中固定传
 * checkInStatus=CHECKED_IN、pharmacyStatus=CHECKED_IN。</p>
 */
public interface PharmacyCheckInListPort {

    PharmacyCheckInPage listCheckedIn(int page, int size);
}
