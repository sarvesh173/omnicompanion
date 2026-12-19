package com.personal.omnicompanion.service

import android.content.ComponentName
import android.service.vr.VrListenerService

/**
 * Minimal VR helper listener (v6.4 "A→Z" special-access parity).
 *
 * Android's Settings › Special app access › "VR helper services" screen
 * only lists apps that declare a service bound by
 * android.permission.BIND_VR_SERVICE exporting the
 * android.service.vr.VrListenerService intent action. This stub makes
 * OmniCompanion selectable in that screen (the toggle row the user
 * photographed on their Vivo) and receives the VR-mode callbacks for
 * agent visibility.
 */
class VrModeListenerService : VrListenerService() {

    override fun onCurrentVrActivityChanged(component: ComponentName?) {
        // Called with the current VR activity when VR mode state changes
        // (null when leaving VR). No further action is required for the
        // special-access grant; the bridge logs everything else.
    }
}
