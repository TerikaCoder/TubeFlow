package com.tubeflow.app.ui.settings

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.navigation.NavController
import androidx.navigation.fragment.findNavController
import com.tubeflow.app.R

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navController = findNavController()
        view.findViewById<View>(R.id.settings_appearance_card).setOnClickListener {
            openCategory(navController, SettingsCategoryFragment.CATEGORY_APPEARANCE)
        }
        view.findViewById<View>(R.id.settings_playback_card).setOnClickListener {
            openCategory(navController, SettingsCategoryFragment.CATEGORY_PLAYBACK)
        }
        view.findViewById<View>(R.id.settings_home_card).setOnClickListener {
            openCategory(navController, SettingsCategoryFragment.CATEGORY_HOME)
        }
        view.findViewById<View>(R.id.settings_engine_card).setOnClickListener {
            openCategory(navController, SettingsCategoryFragment.CATEGORY_ENGINE)
        }
        view.findViewById<View>(R.id.settings_cookies_card).setOnClickListener {
            openCategory(navController, SettingsCategoryFragment.CATEGORY_COOKIES)
        }
        view.findViewById<View>(R.id.settings_credits_card).setOnClickListener {
            openCategory(navController, SettingsCategoryFragment.CATEGORY_CREDITS)
        }
    }

    private fun openCategory(navController: NavController, category: String) {
        if (navController.currentDestination?.id != R.id.nav_settings) return
        val args = Bundle().apply { putString(SettingsCategoryFragment.ARG_CATEGORY, category) }
        navController.navigate(R.id.nav_settings_category, args)
    }
}
