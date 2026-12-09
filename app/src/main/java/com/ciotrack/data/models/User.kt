package com.ciotrack.data.models

data class User(
    val id: String = "",
    val username: String = "",
    val fullName: String = "",
    val storeName: String = "",
    val email: String = "",
    val role: String = "store_owner",
    val createdAt: String = "",
    val lastLogin: String = ""
)

data class UserProfile(
    val id: String = "",
    val username: String = "",
    val fullName: String = "",
    val storeName: String = "",
    val email: String = "",
    val role: String = "store_owner",
    val createdAt: String = "",
    val updatedAt: String = ""
)