package com.twicebaked.launcher.steam

import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import kotlinx.coroutines.future.await

/**
 * Checks that the signed-in account actually owns an app before we download anything.
 *
 * Steam sends the account's licenses (packages) right after logon; each package lists
 * the app IDs it grants. We resolve the packages through PICS and look for the app.
 */
object Ownership {
    /** Which of [appIds] (base game, DLC) the account owns. */
    suspend fun ownedApps(session: SteamSession, appIds: Set<Int>): Set<Int> {
        val licenses = session.licenses.await()
        val requests = licenses.map { PICSRequest(it.packageID, it.accessToken) }
        val info = session.apps.picsGetProductInfo(emptyList(), requests).toFuture().await()
        return info.results.asSequence()
            .flatMap { it.packages.values.asSequence() }
            .flatMap { pkg -> pkg.keyValues["appids"].children.asSequence().map { it.asInteger() } }
            .filter { it in appIds }
            .toSet()
    }
}
