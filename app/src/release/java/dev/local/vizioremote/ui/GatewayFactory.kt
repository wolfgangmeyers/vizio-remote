package dev.local.vizioremote.ui

import android.content.Context
import android.content.Intent

object GatewayFactory {
    fun discovery(context: Context, intent: Intent): dev.local.vizioremote.discovery.TvDiscovery = dev.local.vizioremote.discovery.AndroidTvDiscovery(context)

    fun create(context: Context, intent: Intent): RemoteGateway = RealRemoteGateway(context)
}
