/*
 * Copyright (C) 2026 LibreTorrent fork contributors
 *
 * This file is part of LibreTorrent.
 *
 * LibreTorrent is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LibreTorrent is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LibreTorrent.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.proninyaroslav.libretorrent.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.proninyaroslav.libretorrent.core.RepositoryHelper;
import org.proninyaroslav.libretorrent.core.model.TorrentEngine;
import org.proninyaroslav.libretorrent.core.settings.SettingsRepository;
import org.proninyaroslav.libretorrent.core.utils.Utils;
import org.proninyaroslav.libretorrent.service.TorrentService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/*
 * An exported receiver that lets a script on the device drive the client.
 *
 * It is deliberately not guarded by an Android permission: the intended caller is Termux, which
 * cannot hold a third party custom permission. Instead every broadcast has to carry the key shown
 * on the remote control settings page, and the whole receiver does nothing unless the user turned
 * remote control on there. Both checks are off by default.
 */

public class RemoteControlReceiver extends BroadcastReceiver {
    private static final String TAG = RemoteControlReceiver.class.getSimpleName();

    public static final String ACTION_SET_PORT = "org.proninyaroslav.libretorrent.remote.ACTION_SET_PORT";
    public static final String ACTION_PAUSE_ALL = "org.proninyaroslav.libretorrent.remote.ACTION_PAUSE_ALL";
    public static final String ACTION_RESUME_ALL = "org.proninyaroslav.libretorrent.remote.ACTION_RESUME_ALL";

    public static final String EXTRA_KEY = "key";
    public static final String EXTRA_PORT = "port";

    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;

    /*
     * The work touches SharedPreferences and the torrent session, so it's kept off the main thread
     * to avoid stalling it (and to avoid an ANR if libtorrent is slow to re-open its sockets).
     */
    private static final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!ACTION_SET_PORT.equals(action)
                && !ACTION_PAUSE_ALL.equals(action)
                && !ACTION_RESUME_ALL.equals(action)) {
            return;
        }

        Context appContext = context.getApplicationContext();
        String providedKey = intent.getStringExtra(EXTRA_KEY);
        Integer port = parsePort(intent);
        PendingResult pendingResult = goAsync();

        executor.execute(() -> {
            try {
                handle(appContext, action, providedKey, port);

            } catch (Exception e) {
                Log.e(TAG, "Failed to handle " + action + ": " + Log.getStackTraceString(e));

            } finally {
                pendingResult.finish();
            }
        });
    }

    private static void handle(@NonNull Context context, @NonNull String action,
                               @Nullable String providedKey, @Nullable Integer port) {
        SettingsRepository pref = RepositoryHelper.getSettingsRepository(context);

        if (!pref.remoteControlEnabled()) {
            Log.w(TAG, "Ignoring " + action + ": remote control is disabled in settings");
            return;
        }
        if (!isKeyValid(pref, providedKey)) {
            Log.w(TAG, "Ignoring " + action + ": missing or incorrect key");
            return;
        }

        switch (action) {
            case ACTION_SET_PORT -> setPort(context, pref, port);
            case ACTION_PAUSE_ALL ->
                    forwardToService(context, NotificationReceiver.NOTIFY_ACTION_PAUSE_ALL);
            case ACTION_RESUME_ALL ->
                    forwardToService(context, NotificationReceiver.NOTIFY_ACTION_RESUME_ALL);
        }
    }

    private static boolean isKeyValid(@NonNull SettingsRepository pref, @Nullable String providedKey) {
        if (providedKey == null)
            return false;

        /* Constant time comparison, so a caller can't learn the key one character at a time */
        return MessageDigest.isEqual(
                providedKey.getBytes(StandardCharsets.UTF_8),
                pref.remoteControlKey().getBytes(StandardCharsets.UTF_8));
    }

    private static void setPort(@NonNull Context context, @NonNull SettingsRepository pref,
                                @Nullable Integer port) {
        if (port == null || port < MIN_PORT || port > MAX_PORT) {
            Log.w(TAG, "Ignoring " + ACTION_SET_PORT + ": port must be an integer in "
                    + MIN_PORT + ".." + MAX_PORT + ", got " + port);
            return;
        }

        /*
         * Same three values the port settings page writes: a single port range with random port
         * turned off. Written before applying so the settings UI and the session agree.
         */
        pref.useRandomPort(false);
        pref.portRangeFirst(port);
        pref.portRangeSecond(port);

        /*
         * Only re-apply if the engine is already up. When it isn't, the preferences above are
         * enough: the engine reads them when it's constructed.
         */
        TorrentEngine engine = TorrentEngine.getExistingInstance();
        if (engine != null)
            engine.applyListeningPort();

        Log.i(TAG, "Listening port set to " + port);
    }

    private static void forwardToService(@NonNull Context context, @NonNull String serviceAction) {
        /*
         * Starting the service just to pause it would be backwards, and starting it to resume would
         * turn a stray broadcast into unexpected torrent traffic. If nothing is running there is
         * nothing seeding either, so there's nothing to do.
         */
        TorrentEngine engine = TorrentEngine.getExistingInstance();
        if (engine == null || !engine.isRunning()) {
            Log.i(TAG, "Ignoring " + serviceAction + ": the torrent session isn't running");
            return;
        }

        Intent i = new Intent(context, TorrentService.class);
        i.setAction(serviceAction);
        Utils.startServiceBackground(context, i);
    }

    /*
     * am broadcast can pass the port either as an int (--ei port N) or as a string (--es port N),
     * so both are accepted.
     */
    @Nullable
    private static Integer parsePort(@NonNull Intent intent) {
        Bundle extras = intent.getExtras();
        if (extras == null)
            return null;

        Object value = extras.get(EXTRA_PORT);
        if (value instanceof Integer i)
            return i;
        if (value instanceof String s) {
            try {
                return Integer.parseInt(s.trim());

            } catch (NumberFormatException e) {
                return null;
            }
        }

        return null;
    }
}
