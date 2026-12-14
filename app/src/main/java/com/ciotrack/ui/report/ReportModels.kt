package com.ciotrack.ui.report

import android.bluetooth.BluetoothDevice
import com.ciotrack.data.models.TransactionResponse
import java.util.Date

data class ReportState(
    val transactions: List<TransactionResponse>, val isLoading: Boolean, val isExportingPDF: Boolean,
    val selectedWallet: String?, val selectedType: String?, val startDate: Date?, val endDate: Date?,
    val storeName: String, val currentDate: String,
    val showPrinterDialog: Boolean, val isPrinting: Boolean, val pairedDevices: List<BluetoothDevice>
) { val hasActiveFilters: Boolean get() = startDate != null || endDate != null || selectedWallet != null || selectedType != null }

data class ReportCallbacks(
    val onWalletSelected: (String) -> Unit, val onTypeSelected: (String) -> Unit,
    val onStartDateChange: (Date?) -> Unit, val onEndDateChange: (Date?) -> Unit,
    val onExportPDF: () -> Unit, val onBackClick: () -> Unit,
    val onDismissPrinterDialog: () -> Unit, val onPrintSelected: (String) -> Unit,
    val onRefreshDevices: () -> Unit,
    val getDeviceName: (BluetoothDevice) -> String, val getDeviceAddress: (BluetoothDevice) -> String
)

data class ReportOptions(val walletTypes: List<String>, val transactionTypes: List<String>)