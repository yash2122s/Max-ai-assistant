package com.example.features.calls

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService

class MaxCallScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (Build.VERSION.SDK_INT >= 29 && details.callDirection != Call.Details.DIRECTION_INCOMING) return
        val number = details.handle?.schemeSpecificPart
        respondToCall(details, CallResponse.Builder().build())
        if (!number.isNullOrBlank()) {
            IncomingCallManager.handleIncomingCall(applicationContext, number)
        }
    }
}
