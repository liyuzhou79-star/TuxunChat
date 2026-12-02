package com.tuxunchat.android.util

/**
 * Which foreground apps must auto-pause a screen share
 * (§59.12's payment list, completed in §65 F3).
 *
 * The design card always promised "payment apps plus the
 * mainstream banks' package table"; the first implementation
 * shipped only the four payment apps as exact names, so
 * switching to a mobile-banking app mid-share paused nothing.
 * This is the completed table as pure logic so the matching
 * rules are unit-testable:
 *
 *  - [EXACT_PACKAGES] match on equality only (a lookalike
 *    suffix such as `cmb.pb.fake` must NOT match).
 *  - [PACKAGE_PREFIXES] are namespaces stored WITH their
 *    trailing dot, so `com.bankcomm.Bankcomm` and
 *    `com.bankcomm.bank` both match while `com.bankcommx.…`
 *    (a different, lookalike namespace) does not.
 *
 * Package names were cross-checked on 2026-12-02 against the
 * Huawei AppGallery official package table and the ACL4SSR
 * mainland-app process list — never written from memory.
 */
object PaymentForegroundLogic {

    /** Exact package names: payment apps + verified bank apps. */
    val EXACT_PACKAGES: Set<String> = setOf(
        // Payment apps (§59.12 original four).
        "com.eg.android.AlipayGphone", // 支付宝
        "com.unionpay", // 云闪付
        "com.tencent.mm", // 微信（含微信支付）
        "com.tencent.mobileqq", // QQ（含 QQ 钱包）
        // Bank apps whose exact package is verified.
        "com.icbc", // 工商银行
        "com.chinamworld.main", // 建设银行
        "com.chinamworld.bocmbci", // 中国银行
        "com.android.bankabc", // 农业银行
        "cmb.pb", // 招商银行
        "com.bankcomm.Bankcomm", // 交通银行
        "com.yitong.mbank.psbc" // 邮储银行
    )

    /** Bank namespaces (trailing dot included): any app the
     *  bank publishes under its own namespace counts. */
    val PACKAGE_PREFIXES: List<String> = listOf(
        "com.icbc.", // 工商银行系
        "com.chinamworld.", // 建设银行／中国银行系
        "com.bankcomm.", // 交通银行系
        "cn.com.cmbc.", // 民生银行
        "cn.com.spdb.", // 浦发银行
        "com.pingan.paces.", // 平安银行
        "com.cib.", // 兴业银行
        "com.ecitic.", // 中信银行
        "com.cebbank.", // 光大银行
        "com.cgbchina.", // 广发银行
        "com.hxb.", // 华夏银行
        "com.bankofbeijing.", // 北京银行
        "cn.gov.pbc." // 数字人民币
    )

    /** True when [packageName] is a payment or banking app
     *  whose screen must never be shared. Null-safe. */
    fun isPaymentApp(packageName: String?): Boolean {
        val pkg = packageName ?: return false
        if (pkg in EXACT_PACKAGES) return true
        return PACKAGE_PREFIXES.any { pkg.startsWith(it) }
    }
}
