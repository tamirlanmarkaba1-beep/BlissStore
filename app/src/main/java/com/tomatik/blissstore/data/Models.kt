package com.tomatik.blissstore.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class StoreApp(
    val id: String,
    @SerialName("company_id") val companyId: String,
    val name: String,
    @SerialName("package_name") val packageName: String,
    @SerialName("short_desc") val shortDesc: String = "",
    val description: String = "",
    val category: String = "другое",
    @SerialName("icon_path") val iconPath: String? = null,
    @SerialName("apk_path") val apkPath: String? = null,
    @SerialName("apk_url") val apkUrl: String? = null,
    @SerialName("apk_size") val apkSize: Long,
    @SerialName("version_name") val versionName: String,
    @SerialName("version_code") val versionCode: Long,
    val sha256: String,
    @SerialName("cert_sha256") val certSha256: String = "",
    val status: String,
    @SerialName("reject_reason") val rejectReason: String? = null,
    val rating: Double = 0.0,
    @SerialName("rating_count") val ratingCount: Int = 0,
    val downloads: Long = 0,
    @SerialName("company_name") val companyName: String = "",
    @SerialName("company_verified") val companyVerified: Boolean = false,
)

@Serializable
data class Company(
    val id: String,
    @SerialName("owner_id") val ownerId: String,
    val name: String,
    val description: String = "",
    @SerialName("logo_path") val logoPath: String? = null,
    @SerialName("is_verified") val verified: Boolean = false,
    @SerialName("is_owner_company") val isOwnerCompany: Boolean = false,
)

@Serializable
data class Profile(val id: String, val email: String? = null, @SerialName("display_name") val displayName: String = "")

@Serializable
data class Permissions(@SerialName("is_owner") val isOwner: Boolean = false, @SerialName("is_moderator") val isModerator: Boolean = false)

@Serializable
data class VerificationRequest(
    val id: String,
    @SerialName("company_id") val companyId: String,
    val message: String = "",
    val status: String,
    @SerialName("review_note") val reviewNote: String? = null,
)

@Serializable
data class ModeratorRow(@SerialName("company_id") val companyId: String)

@Serializable
data class LogEntry(
    val id: Long,
    val action: String,
    @SerialName("target_type") val targetType: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class Session(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val userId: String,
    val email: String,
)

val CATEGORIES = listOf("игры", "инструменты", "общение", "мультимедиа", "образование", "продуктивность", "другое")
