package com.openwatt.droid.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.openwatt.droid.R
import com.openwatt.droid.databinding.ActivityDashboardBinding
import com.openwatt.droid.model.Server
import com.openwatt.droid.network.CliClient
import com.openwatt.droid.repository.ServerRepository
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.ui.frame.AppFrame
import com.openwatt.droid.ui.frame.AppearanceSheet
import com.openwatt.droid.ui.frame.FrameHost
import com.openwatt.droid.ui.fragments.ConfigBrowserFragment
import com.openwatt.droid.ui.fragments.DevicesFragment
import com.openwatt.droid.ui.fragments.EnergyFragment
import com.openwatt.droid.ui.fragments.HomeFragment
import com.openwatt.droid.viewmodel.DashboardViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The app's frame round its four pages: Home, Devices, Energy and Config.
 * The frame and how it looks follow the web client's redesign.
 */
class DashboardActivity : AppCompatActivity(), FrameHost {
    private lateinit var binding: ActivityDashboardBinding
    private val viewModel: DashboardViewModel by viewModels()
    private var currentServerId: String? = null
    private var currentTab = TAB_HOME
    internal var appearance: AppearanceSheet? = null
        private set
    private var stopThemeWatch: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // The pages not yet redrawn take light or dark from here, so they agree with the frame.
        applyNightMode()
        super.onCreate(savedInstanceState)

        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        currentServerId = intent.getStringExtra(EXTRA_SERVER_ID)
        if (currentServerId == null) {
            Toast.makeText(this, "No server selected", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        currentTab = savedInstanceState?.getString(STATE_TAB) ?: TAB_HOME
        setupFrame()
        viewModel.initialize(currentServerId!!)
        observeViewModel()

        if (savedInstanceState == null) {
            loadFragment(fragmentFor(currentTab))
        } else if (savedInstanceState.getBoolean(STATE_APPEARANCE)) {
            showAppearance(savedInstanceState.getString(STATE_APPEARANCE_FOCUS))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, currentTab)
        outState.putBoolean(STATE_APPEARANCE, appearance?.isShowing == true)
        outState.putString(STATE_APPEARANCE_FOCUS, appearance?.focused())
    }

    override fun onDestroy() {
        stopThemeWatch?.invoke()
        appearance?.dismiss()
        super.onDestroy()
    }

    private fun applyNightMode() {
        AppCompatDelegate.setDefaultNightMode(
            when (ThemeStore.choice(this).mode) {
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            },
        )
    }

    private fun setupFrame() {
        val frame = binding.frame
        frame.setDestinations(DESTINATIONS)
        frame.setCurrent(currentTab)
        frame.onDestination = { id -> openTab(id) }
        frame.onNode = { showServerPicker() }
        frame.onAppearance = { showAppearance() }
        frame.onMore = { anchor -> showMore(anchor) }
        frame.onBack = { onBackPressedDispatcher.onBackPressed() }
        dressFrame()
        stopThemeWatch = ThemeStore.onChange {
            // A change of light or dark draws the whole activity again; any other change only the frame and its page.
            applyNightMode()
            dressFrame()
            reloadCurrentTab()
        }
    }

    /** Draw the frame, and the system's own bars above and below it, with the chosen theme. */
    private fun dressFrame() {
        val theme = ThemeStore.theme(this)
        binding.frame.dress(Skin(this, theme))
        val edge = theme.wash?.first() ?: theme.background
        window.statusBarColor = edge
        window.navigationBarColor = theme.wash?.last() ?: theme.background
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !theme.dark
            isAppearanceLightNavigationBars = !theme.dark
        }
    }

    override fun setBack(label: String?) = binding.frame.setBack(label)

    private fun showAppearance(focus: String? = null) {
        appearance?.dismiss()
        appearance = AppearanceSheet(this).also { it.show(focus) }
    }

    private fun showMore(anchor: View) {
        PopupMenu(this, anchor).apply {
            menuInflater.inflate(R.menu.dashboard_menu, menu)
            setOnMenuItemClickListener { onOptionsItemSelected(it) }
            show()
        }
    }

    private fun observeViewModel() {
        viewModel.serverName.observe(this) { name ->
            binding.frame.setNode(name, if (viewModel.isOnline.value == true) "online" else "offline")
        }

        viewModel.isOnline.observe(this) { isOnline ->
            binding.frame.setNode(viewModel.serverName.value, if (isOnline) "online" else "offline")
        }
    }

    private fun showServerPicker() {
        val servers = viewModel.allServers.value ?: return

        val dialogView = layoutInflater.inflate(R.layout.dialog_server_picker, null)
        val radioGroup = dialogView.findViewById<android.widget.RadioGroup>(R.id.rg_servers)
        val btnAddServer = dialogView.findViewById<android.widget.Button>(R.id.btn_add_server)

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()

        // Populate server list
        servers.forEachIndexed { index, server ->
            val itemView = layoutInflater.inflate(R.layout.item_server_picker, radioGroup, false)
            val radioButton = itemView.findViewById<android.widget.RadioButton>(R.id.rb_server)
            val deleteButton = itemView.findViewById<android.widget.ImageButton>(R.id.btn_delete)

            radioButton.text = server.name
            radioButton.id = index
            radioButton.isChecked = server.id == currentServerId

            // Handle server selection
            radioButton.setOnClickListener {
                if (server.id != currentServerId) {
                    currentServerId = server.id
                    viewModel.switchToServer(server.id)
                    reloadCurrentTab()
                }
                dialog.dismiss()
            }

            // Handle server deletion
            deleteButton.setOnClickListener {
                showDeleteConfirmation(server, dialog)
            }

            // Disable delete if only one server
            if (servers.size == 1) {
                deleteButton.isEnabled = false
                deleteButton.alpha = 0.3f
            }

            radioGroup.addView(itemView)
        }

        // Handle "Add Server" button
        btnAddServer.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, ServerRegistrationActivity::class.java)
            startActivity(intent)
        }

        dialog.show()
    }

    private fun showDeleteConfirmation(server: com.openwatt.droid.model.Server, pickerDialog: AlertDialog) {
        AlertDialog.Builder(this)
            .setTitle("Delete Server")
            .setMessage("Are you sure you want to delete \"${server.name}\"?")
            .setPositiveButton("Delete") { _, _ ->
                val serverRepository = ServerRepository(this)
                val allServers = serverRepository.getAllServers()

                // If we're deleting the current server, find a replacement
                if (server.id == currentServerId) {
                    val currentIndex = allServers.indexOfFirst { it.id == server.id }

                    // Delete the server first
                    serverRepository.deleteServer(server.id)

                    // Get remaining servers after deletion
                    val remainingServers = serverRepository.getAllServers()

                    // Try to get next server: prefer same index (which is now the next server down),
                    // otherwise get previous (index - 1)
                    val nextServer = when {
                        remainingServers.isEmpty() -> null
                        currentIndex < remainingServers.size -> remainingServers[currentIndex]  // Next down
                        else -> remainingServers[currentIndex - 1]  // Previous (now last)
                    }

                    if (nextServer != null) {
                        // Switch to next available server
                        currentServerId = nextServer.id
                        serverRepository.setCurrentServer(nextServer.id)
                        viewModel.switchToServer(nextServer.id)
                        reloadCurrentTab()
                        pickerDialog.dismiss()
                    } else {
                        // No servers left, go to registration
                        pickerDialog.dismiss()
                        disconnect()
                    }
                } else {
                    // Just delete the non-current server
                    serverRepository.deleteServer(server.id)
                    viewModel.initialize(currentServerId!!)
                    // Close and reopen the picker dialog to show updated list
                    pickerDialog.dismiss()
                    showServerPicker()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun fragmentFor(tab: String): Fragment = when (tab) {
        TAB_DEVICES -> DevicesFragment.newInstance(currentServerId!!)
        TAB_ENERGY -> EnergyFragment.newInstance(currentServerId!!)
        TAB_CONFIG -> ConfigBrowserFragment.newInstance(currentServerId!!)
        else -> HomeFragment.newInstance(currentServerId!!)
    }

    /** Go to one of the four pages, leaving whatever the last one had opened. */
    private fun openTab(tab: String) {
        currentTab = tab
        binding.frame.setCurrent(tab)
        binding.frame.setBack(null)
        supportFragmentManager.popBackStack(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)
        loadFragment(fragmentFor(tab))
    }

    private fun loadFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.nav_host_fragment, fragment)
            .commit()
    }

    private fun reloadCurrentTab() {
        if (supportFragmentManager.isStateSaved) return
        openTab(currentTab)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_system_info -> {
                showSystemInfo()
                true
            }
            R.id.action_console -> {
                openConsole()
                true
            }
            R.id.action_logs -> {
                openLogs()
                true
            }
            R.id.action_disconnect -> {
                disconnect()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun showSystemInfo() {
        val serverRepository = ServerRepository(this)
        val server = currentServerId?.let { serverRepository.getServer(it) } ?: return
        val cliClient = CliClient()
        val sync = com.openwatt.droid.network.SyncClientManager.get(server)

        // Inflate dialog view
        val dialogView = layoutInflater.inflate(R.layout.dialog_system_info, null)
        val textView = dialogView.findViewById<TextView>(R.id.tv_system_info)

        // Create dialog
        val dialog = AlertDialog.Builder(this)
            .setTitle("System Info")
            .setView(dialogView)
            .setNegativeButton("Close", null)
            .create()

        // Start polling coroutine
        var pollingJob: Job? = null
        pollingJob = lifecycleScope.launch {
            while (isActive) {
                try {
                    // Sync socket first; REST fallback while it's down.
                    val result = sync.cmd("/system/sysinfo").map { it.text }.recoverCatching {
                        cliClient.executeCommand(server, "/system/sysinfo").getOrThrow().output
                    }
                    result.onSuccess { output ->
                        textView.text = output
                    }.onFailure { exception ->
                        textView.text = "Error: ${exception.message}"
                    }
                } catch (e: Exception) {
                    textView.text = "Error: ${e.message}"
                }
                delay(1000) // Poll every 1 second
            }
        }

        // Cancel polling when dialog is dismissed
        dialog.setOnDismissListener {
            pollingJob?.cancel()
        }

        dialog.show()
    }

    private fun openConsole() {
        val intent = Intent(this, ConsoleActivity::class.java).apply {
            putExtra(ConsoleActivity.EXTRA_SERVER_ID, currentServerId)
        }
        startActivity(intent)
    }

    private fun openLogs() {
        val intent = Intent(this, LogActivity::class.java).apply {
            putExtra(LogActivity.EXTRA_SERVER_ID, currentServerId)
        }
        startActivity(intent)
    }

    private fun disconnect() {
        val serverRepository = ServerRepository(this)
        serverRepository.clearCurrentServer()

        val intent = Intent(this, ServerRegistrationActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    companion object {
        const val EXTRA_SERVER_ID = "server_id"
        private const val STATE_TAB = "tab"
        private const val STATE_APPEARANCE = "appearance"
        private const val STATE_APPEARANCE_FOCUS = "appearance.focus"

        const val TAB_HOME = "home"
        const val TAB_DEVICES = "devices"
        const val TAB_ENERGY = "energy"
        const val TAB_CONFIG = "config"

        /** The four pages, in the web client's order. */
        val DESTINATIONS = listOf(
            AppFrame.Destination(TAB_HOME, "Home", "home"),
            AppFrame.Destination(TAB_DEVICES, "Devices", "devices"),
            AppFrame.Destination(TAB_ENERGY, "Energy", "energy"),
            AppFrame.Destination(TAB_CONFIG, "Config", "config"),
        )
    }
}
