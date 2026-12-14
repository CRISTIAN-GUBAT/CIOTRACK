package com.ciotrack.ui.admin

import com.ciotrack.data.models.UserProfile

data class AdminDashboardState(
    val adminName: String, val storeName: String, val currentDate: String, val currentTime: String,
    val users: List<UserProfile>, val isLoading: Boolean, val errorMessage: String?,
    val registeredCount: Int, val activeCount: Int, val totalTransactions: Int,
    val isAdmin: Boolean, val selectedTab: Int, val showUserDetailDialog: Boolean,
    val selectedUser: UserProfile?, val showArchiveConfirmDialog: Boolean,
    val showUnarchiveConfirmDialog: Boolean, val userToArchive: UserProfile?, val userToUnarchive: UserProfile?
)

data class AdminDashboardItemActions(
    val onTabSelected: (Int) -> Unit, val onArchiveUser: (UserProfile) -> Unit,
    val onUnarchiveUser: (UserProfile) -> Unit, val onUserClick: (UserProfile) -> Unit,
    val onProfileClick: () -> Unit, val onDashboardClick: () -> Unit
)

data class AdminDashboardDialogActions(
    val onLogoutClick: () -> Unit, val onRetry: () -> Unit,
    val onDismissUserDetail: () -> Unit, val onConfirmArchive: () -> Unit,
    val onConfirmUnarchive: () -> Unit, val onDismissArchiveDialog: () -> Unit,
    val onDismissUnarchiveDialog: () -> Unit
)

data class AdminDashboardActions(val items: AdminDashboardItemActions, val dialogs: AdminDashboardDialogActions)

data class UserFilterState(
    val showArchived: Boolean, val searchQuery: String, val displayUsers: List<UserProfile>,
    val onShowArchivedChange: (Boolean) -> Unit, val onSearchQueryChange: (String) -> Unit
)