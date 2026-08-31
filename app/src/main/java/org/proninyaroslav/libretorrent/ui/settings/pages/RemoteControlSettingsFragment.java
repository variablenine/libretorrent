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

package org.proninyaroslav.libretorrent.ui.settings.pages;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.SwitchPreferenceCompat;

import com.google.android.material.snackbar.Snackbar;

import org.proninyaroslav.libretorrent.R;
import org.proninyaroslav.libretorrent.core.RepositoryHelper;
import org.proninyaroslav.libretorrent.core.settings.SettingsRepository;
import org.proninyaroslav.libretorrent.receiver.RemoteControlReceiver;
import org.proninyaroslav.libretorrent.ui.settings.CustomPreferenceFragment;

public class RemoteControlSettingsFragment extends CustomPreferenceFragment
        implements Preference.OnPreferenceChangeListener {
    private SettingsRepository pref;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Context context = requireContext().getApplicationContext();
        pref = RepositoryHelper.getSettingsRepository(context);

        String keyEnable = getString(R.string.pref_key_remote_control_enable);
        SwitchPreferenceCompat enable = findPreference(keyEnable);
        if (enable != null) {
            enable.setChecked(pref.remoteControlEnabled());
            enable.setOnPreferenceChangeListener(this);
        }

        String keyControlKey = getString(R.string.pref_key_remote_control_key);
        Preference controlKey = findPreference(keyControlKey);
        if (controlKey != null) {
            controlKey.setSummary(pref.remoteControlKey());
            controlKey.setOnPreferenceClickListener((p) -> {
                copyToClipboard(getString(R.string.pref_remote_control_key), pref.remoteControlKey());
                return true;
            });
        }

        String keyRegenerate = getString(R.string.pref_key_remote_control_regenerate_key);
        Preference regenerate = findPreference(keyRegenerate);
        if (regenerate != null) {
            regenerate.setOnPreferenceClickListener((p) -> {
                String newKey = pref.regenerateRemoteControlKey();
                if (controlKey != null) {
                    controlKey.setSummary(newKey);
                }
                showSnackbar(getString(R.string.pref_remote_control_key_regenerated));
                return true;
            });
        }

        String keyComponent = getString(R.string.pref_key_remote_control_component);
        Preference component = findPreference(keyComponent);
        if (component != null) {
            String name = getComponentName(context);
            component.setSummary(name);
            component.setOnPreferenceClickListener((p) -> {
                copyToClipboard(getString(R.string.pref_remote_control_component), name);
                return true;
            });
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.appBar.setTitle(R.string.pref_header_remote_control);
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.pref_remote_control, rootKey);
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (preference.getKey().equals(getString(R.string.pref_key_remote_control_enable))) {
            pref.remoteControlEnabled((boolean) newValue);
        }

        return true;
    }

    /*
     * The value an "am broadcast -n" call needs. The class name is resolved against the namespace
     * while the package comes from the application ID, so the two halves differ in this fork and
     * the value is built at runtime rather than written into the strings.
     */
    private static String getComponentName(@NonNull Context context) {
        return new ComponentName(context, RemoteControlReceiver.class).flattenToShortString();
    }

    private void copyToClipboard(@NonNull String label, @NonNull String value) {
        var clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) {
            return;
        }

        clipboard.setPrimaryClip(ClipData.newPlainText(label, value));

        /* Android 13 and up shows its own copy confirmation, so don't stack a second one on it */
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            showSnackbar(getString(R.string.pref_remote_control_copied));
        }
    }

    private void showSnackbar(@NonNull String text) {
        if (binding == null) {
            return;
        }

        Snackbar.make(binding.coordinatorLayout, text, Snackbar.LENGTH_SHORT).show();
    }
}
