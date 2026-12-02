package com.tuxunchat.android.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §65 F3: the screen-share auto-pause table. Positives are the
 * package names cross-checked against the Huawei AppGallery
 * official package table and the ACL4SSR mainland-app list
 * (2026-12-02); negatives are lookalikes that must NOT pause a
 * share (a wrong pause is recoverable, but a sloppy matcher
 * that fires on unrelated apps would train users to ignore
 * the protection).
 */
class PaymentForegroundLogicTest {

    @Test
    fun paymentAppsMatch() {
        for (pkg in listOf(
            "com.eg.android.AlipayGphone", // 支付宝
            "com.unionpay", // 云闪付
            "com.tencent.mm", // 微信
            "com.tencent.mobileqq" // QQ
        )) {
            assertTrue(pkg, PaymentForegroundLogic.isPaymentApp(pkg))
        }
    }

    @Test
    fun bankAppsMatch() {
        for (pkg in listOf(
            "com.icbc", // 工商银行（精确名）
            "com.icbc.icbcasia", // 工行系（前缀）
            "com.chinamworld.main", // 建设银行
            "com.chinamworld.bocmbci", // 中国银行
            "com.android.bankabc", // 农业银行
            "cmb.pb", // 招商银行
            "com.bankcomm.Bankcomm", // 交通银行
            "com.bankcomm.bank", // 交通银行（另一包名形态）
            "cn.com.cmbc.newmbank", // 民生银行
            "cn.com.spdb.mobilebank.per", // 浦发银行
            "com.yitong.mbank.psbc", // 邮储银行
            "com.pingan.paces.ccms", // 平安银行
            "com.cib.cibmb", // 兴业银行
            "com.ecitic.bank.mobile", // 中信银行
            "com.cebbank.mobile.cemb", // 光大银行
            "com.cgbchina.xpt", // 广发银行
            "com.hxb.mobile.client", // 华夏银行
            "com.bankofbeijing.mobilebanking", // 北京银行
            "cn.gov.pbc.dcep" // 数字人民币
        )) {
            assertTrue(pkg, PaymentForegroundLogic.isPaymentApp(pkg))
        }
    }

    @Test
    fun lookalikesAndOrdinaryAppsDoNotMatch() {
        for (pkg in listOf(
            "cmb.pb.fake", // 精确名不许被后缀冒名
            "com.bankcommx.fake", // 命名空间锚定在点上
            "com.icbcasia.fake", // 同上
            "com.tencent.mm.fake", // 精确名后缀冒名
            "com.example.bank", // 无关应用
            "com.tuxunchat.android", // 我们自己
            "com.google.android.youtube" // 正在分享的目标类应用
        )) {
            assertFalse(pkg, PaymentForegroundLogic.isPaymentApp(pkg))
        }
        assertFalse(PaymentForegroundLogic.isPaymentApp(null))
        assertFalse(PaymentForegroundLogic.isPaymentApp(""))
    }
}
