package com.openwatt.droid.ui.fragments

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.openwatt.droid.model.ValueFormatter
import com.openwatt.droid.theme.Skin
import com.openwatt.droid.theme.ThemeStore
import com.openwatt.droid.ui.ElementHistorySheet
import com.openwatt.droid.ui.devices.DevicesView
import com.openwatt.droid.ui.frame.FrameHost
import com.openwatt.droid.viewmodel.DevicesViewModel

/**
 * The Devices page: [DevicesView] draws it, [DevicesViewModel] reads the
 * devices and sends what is asked of them. This joins the two, and keeps what
 * was open across the page being rebuilt.
 */
class DevicesFragment : Fragment() {
    private val viewModel: DevicesViewModel by viewModels()
    private var page: DevicesView? = null
    private var serverId: String? = null

    /** The system's back leaves the open device while it covers the list. */
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            page?.back()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        serverId = arguments?.getString(ARG_SERVER_ID)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = DevicesView(requireContext()).also { page = it }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val page = view as DevicesView
        val context = requireContext()

        page.onWrite = { device, path, wanted -> viewModel.setValue(device.id, path, wanted) }
        page.isPending = { device, path -> viewModel.isPending(device.id, path) }
        page.isFresh = { device, path -> viewModel.isFresh(device.id, path) }
        page.onEdit = { device, path, label, value, unit -> showEditValueDialog(device.id, path, label, value, unit) }
        page.onHistory = { device, path, label, unit ->
            serverId?.let { sid ->
                ElementHistorySheet.newInstance(sid, "${device.id}.$path", label, unit).show(parentFragmentManager, "element_history")
            }
        }
        page.onRetry = { viewModel.retry() }
        page.onOpen = { id -> viewModel.open(id) }
        page.onBackOffer = { offered ->
            back.isEnabled = offered
            (activity as? FrameHost)?.setBack(if (offered) "Devices" else null)
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, back)

        page.dress(Skin(context, ThemeStore.theme(context)))
        savedInstanceState?.let { saved ->
            val openId = saved.getString(STATE_OPEN)
            page.restore(openId, saved.getString(STATE_FILTER) ?: "all", saved.getString(STATE_QUERY).orEmpty())
            viewModel.open(openId)
        }

        observeViewModel(page)
        serverId?.let { viewModel.initialize(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val page = page ?: return
        outState.putString(STATE_OPEN, page.openId)
        outState.putString(STATE_FILTER, page.filter)
        outState.putString(STATE_QUERY, page.query)
    }

    private fun show(page: DevicesView) {
        page.show(
            devices = viewModel.devices.value.orEmpty(),
            loading = viewModel.isLoading.value == true,
            error = viewModel.error.value,
            reachable = viewModel.reachable.value != false,
        )
    }

    private fun observeViewModel(page: DevicesView) {
        viewModel.devices.observe(viewLifecycleOwner) { show(page) }
        viewModel.isLoading.observe(viewLifecycleOwner) { show(page) }
        viewModel.error.observe(viewLifecycleOwner) { show(page) }
        viewModel.reachable.observe(viewLifecycleOwner) { show(page) }

        viewModel.appliedOtherwise.observe(viewLifecycleOwner) { count ->
            if (count > 0) page.refresh()
        }

        viewModel.failedWrite.observe(viewLifecycleOwner) { failed ->
            if (failed == null) return@observe
            viewModel.failureShown()
            // Nothing the node reports has changed, so the switch is put back
            // to what it reports and taken out of waiting.
            page.refresh()
            val value = when (val reported = failed.reported) {
                null -> null
                true -> "on"
                false -> "off"
                else -> ValueFormatter.format(reported, "default", failed.unit)
            }
            val message = if (failed.refused) {
                "${failed.path}: ${failed.reason}\n\n" +
                    (value?.let { "It still reports $it." } ?: "It reports no value.")
            } else {
                "${failed.path}: ${failed.reason}\n\nThe node may have made the change. " +
                    (value?.let { "It last reported $it." } ?: "It has reported no value.")
            }
            AlertDialog.Builder(requireContext())
                .setTitle(if (failed.refused) "Not changed" else "Not confirmed")
                .setMessage(message)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun showEditValueDialog(
        deviceId: String,
        elementPath: String,
        elementName: String,
        currentValue: Any?,
        unit: String?,
    ) {
        val context = requireContext()
        val dp = { dp: Int -> (dp * resources.displayMetrics.density).toInt() }

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(0))
        }

        // Show current value
        val currentLabel = TextView(context).apply {
            text = "Current: ${currentValue ?: "--"}${if (unit != null) " $unit" else ""}"
            textSize = 13f
        }
        layout.addView(currentLabel)

        val input = EditText(context).apply {
            hint = "New value"
            setText(currentValue?.toString() ?: "")
            selectAll()
        }
        layout.addView(input)

        AlertDialog.Builder(context)
            .setTitle(elementName)
            .setView(layout)
            .setPositiveButton("Set") { _, _ ->
                val text = input.text.toString()
                val parsed = parseInputValue(text)
                viewModel.setValue(deviceId, elementPath, parsed)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Parse user input into appropriate type: boolean, number, or string */
    private fun parseInputValue(text: String): Any {
        return when (text.lowercase()) {
            "true", "on" -> true
            "false", "off" -> false
            else -> text.toLongOrNull() ?: text.toDoubleOrNull() ?: text
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        viewModel.stopPolling()
        (activity as? FrameHost)?.setBack(null)
        page = null
    }

    companion object {
        private const val ARG_SERVER_ID = "server_id"
        private const val STATE_OPEN = "devices.open"
        private const val STATE_FILTER = "devices.filter"
        private const val STATE_QUERY = "devices.query"

        fun newInstance(serverId: String): DevicesFragment {
            return DevicesFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_SERVER_ID, serverId)
                }
            }
        }
    }
}
