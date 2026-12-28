package com.planyourtv.policy

/**
 * Vendor apps that replace the phone or tablet with their own child environment: the maker's
 * kids mode, study space or education center. They are independent launchers with their own
 * password and time rules, so a child who opens one leaves this app's child mode behind and
 * cannot get back out without the maker's password. The parent-control guardian treats them as
 * hostile to its own guard for the same reason (Honor 学习空间 is its `guardianExclusivePackages`
 * and Xiaomi 教育中心 is removed from its whitelist outright).
 *
 * They are therefore never an entertainment, study or unlimited app, and are hidden from every
 * picker and from the child desktop. They stay usable when child mode is off or temporarily
 * unlocked, because the parent still owns the device.
 *
 * Exact package names only, applied on every brand: the names are unique to each maker, and a
 * name/keyword match would hide unrelated apps. The list is the one already adapted in
 * parent_control_project (Xiaomi / OPPO / vivo / Honor), plus OPPO's 儿童空间 and Huawei's
 * 儿童乐园 / 教育中心 (public package names; not covered by the guardian).
 */
object ExclusiveSystemModes {
    enum class Kind {
        /** The maker's sandboxed children's launcher. */
        KIDS_MODE,

        /** The maker's learning/study launcher. */
        STUDY_SPACE,

        /** The maker's education center, with a student desktop or kids zone inside. */
        EDUCATION_CENTER,
    }

    data class Entry(
        val packageName: String,
        val brand: String,
        val kind: Kind,
    )

    val entries: List<Entry> = listOf(
        // Xiaomi 小米教育中心: the guardian drops it from its whitelist because it unbinds the
        // accessibility service, and pre-uninstalls it during device-owner setup.
        Entry("com.xiaomi.kidspace", "Xiaomi", Kind.EDUCATION_CENTER),
        // OPPO / OnePlus / realme 学习空间: the guardian's systemModePackages whitelist.
        Entry("com.oplus.studycenter", "OPPO", Kind.STUDY_SPACE),
        // OPPO / OnePlus / realme 儿童空间: public package name; found on a OnePlus 9 (Android 15).
        Entry("com.coloros.childrenspace", "OPPO", Kind.KIDS_MODE),
        // vivo / iQOO 儿童模式: the guardian's systemModePackages whitelist.
        Entry("com.vivo.childrenmode", "vivo", Kind.KIDS_MODE),
        // HONOR 学习空间: the guardian's guardianExclusivePackages, blocked before any exemption.
        Entry("com.hihonor.edulauncher", "HONOR", Kind.STUDY_SPACE),
        // Huawei 儿童乐园 (Kids Corner): public package name.
        Entry("com.huawei.kidsmode", "Huawei", Kind.KIDS_MODE),
        // Huawei 教育中心 (student desktop / kids zone inside it): public package name.
        Entry("com.huawei.educenter", "Huawei", Kind.EDUCATION_CENTER),
    )

    /** Every excluded package, in table order. */
    val packages: Set<String> = entries.mapTo(LinkedHashSet()) { it.packageName }

    /** True for the maker child environments; exact package name only. */
    fun isExclusive(packageName: String): Boolean =
        packageName.isNotEmpty() && packageName in packages
}