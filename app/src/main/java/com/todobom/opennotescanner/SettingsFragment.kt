package com.todobom.opennotescanner

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.todobom.opennotescanner.BuildConfig
import com.todobom.opennotescanner.helpers.AboutFragment
import com.todobom.opennotescanner.helpers.StorageHelper
import com.todobom.opennotescanner.helpers.Utils
import com.todobom.opennotescanner.updates.HaokeUpdateController

/**
 * AndroidX PreferenceFragmentCompat preserving all existing SharedPreferences keys.
 */
class SettingsFragment : PreferenceFragmentCompat() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.settings, rootKey)

        findPreference<Preference>("haoke_check_update_preference")?.apply {
            summary = getString(R.string.haoke_check_update_summary, BuildConfig.VERSION_NAME)
            setOnPreferenceClickListener {
                HaokeUpdateController.checkManually(requireActivity())
                true
            }
        }

        findPreference<Preference>("about_preference")?.setOnPreferenceClickListener {
            AboutFragment().show(parentFragmentManager, "about_view")
            true
        }

        findPreference<Preference>("haoke_tools_preference")?.setOnPreferenceClickListener {
            openExternal(AboutFragment.HAOKE_URL)
            true
        }

        bindExternalLink("github_project_pref", "https://github.com/allgood/OpenNoteScanner")
        bindExternalLink("telegram_pref", "https://telegram.me/OpenNoteScanner")
        bindExternalLink("send_message_pref", "mailto:claudemir@todobom.com")
        bindExternalLink("donate_summary_pref", "https://www.paypal.com/cgi-bin/webscr?cmd=_s-xclick&hosted_button_id=X6XHVCPMRQEL4")
        bindExternalLink("donate_paypal_pref", "https://www.paypal.com/cgi-bin/webscr?cmd=_s-xclick&hosted_button_id=X6XHVCPMRQEL4")
        bindExternalLink("donate_bitcoin", "bitcoin:1H5tqKZoWdqkR54PGe9w67EzBnLXHBFmt9")
        bindExternalLink("privacy_policy_pref", "https://github.com/allgood/OpenNoteScanner/blob/master/PrivacyPolicy.md")

        val donateCategory = findPreference<PreferenceCategory>("donate_pref_category")
        val bitcoinPref = findPreference<Preference>("donate_bitcoin")
        if (donateCategory != null && bitcoinPref != null &&
            !Utils.isPackageInstalled(requireContext(), "de.schildbach.wallet")
        ) {
            donateCategory.removePreference(bitcoinPref)
        }

        val pageFormatPreference = findPreference<ListPreference>("document_page_format")
        val customPageWidth = findPreference<EditTextPreference>("custom_pageformat_width")
        val customPageHeight = findPreference<EditTextPreference>("custom_pageformat_height")

        pageFormatPreference?.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        customPageWidth?.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
        customPageHeight?.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()

        val updateCustomFields: (String?) -> Unit = { value ->
            val enabled = value == "0.0001"
            customPageWidth?.isEnabled = enabled
            customPageHeight?.isEnabled = enabled
        }
        updateCustomFields(pageFormatPreference?.value)
        pageFormatPreference?.setOnPreferenceChangeListener { _, newValue ->
            updateCustomFields(newValue as? String)
            true
        }

        val storageFolderPref = findPreference<EditTextPreference>("storage_folder")
        storageFolderPref?.summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
            val normalized = StorageHelper.normalizeFolderName(pref.text)
            getString(R.string.storage_folder_current, normalized)
        }
        storageFolderPref?.setOnPreferenceChangeListener { _, newValue ->
            val normalized = StorageHelper.normalizeFolderName(newValue as? String)
            if (normalized != newValue) {
                storageFolderPref.text = normalized
                false
            } else {
                true
            }
        }

        for (tagKey in listOf("tag_rocket", "tag_gift", "tag_tv", "tag_bell", "tag_game", "tag_star", "tag_magnet")) {
            findPreference<EditTextPreference>(tagKey)?.summaryProvider =
                EditTextPreference.SimpleSummaryProvider.getInstance()
        }
    }

    private fun bindExternalLink(key: String, url: String) {
        findPreference<Preference>(key)?.setOnPreferenceClickListener {
            openExternal(url)
            true
        }
    }

    private fun openExternal(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.no_browser_found, Toast.LENGTH_SHORT).show()
        }
    }
}
