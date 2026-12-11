package com.flopper.mediacraft.client.screen;

import org.jetbrains.annotations.Nullable;

/**
 * Implemented by screens that refresh their live connection status, server list,
 * and module indicators immediately when network directory or action feedback packets arrive.
 */
public interface LiveRefreshableScreen {
	void onLiveNetworkUpdate(@Nullable Boolean actionOk, @Nullable String feedbackMessage);
}
