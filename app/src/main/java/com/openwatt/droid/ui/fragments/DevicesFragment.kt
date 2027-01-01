package com.openwatt.droid.ui.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
        page.onDismissFailure = { viewModel.failureShown("${it.deviceId}.${it.path}") }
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
            failures = viewModel.failedWrites.value.orEmpty().map { failure(it) },
        )
    }

    /**
     * A write that failed, in words. A write the node refused, or that never
     * left, changed nothing. One with no answer may have been made.
     */
    private fun failure(failed: DevicesViewModel.FailedWrite): DevicesView.Failure {
        val value = when (val reported = failed.reported) {
            null -> null
            true -> "on"
            false -> "off"
            else -> ValueFormatter.format(reported, "default", failed.unit)
        }
        val text = if (failed.refused) {
            "${failed.path}: ${failed.reason}\n\n" +
                (value?.let { "It still reports $it." } ?: "It reports no value.")
        } else {
            "${failed.path}: ${failed.reason}\n\nThe node may have made the change. " +
                (value?.let { "It last reported $it." } ?: "It has reported no value.")
        }
        return DevicesView.Failure(failed.deviceId, failed.elementPath, if (failed.refused) "Not changed" else "Not confirmed", text)
    }

    private fun observeViewModel(page: DevicesView) {
        viewModel.devices.observe(viewLifecycleOwner) { show(page) }
        viewModel.isLoading.observe(viewLifecycleOwner) { show(page) }
        viewModel.error.observe(viewLifecycleOwner) { show(page) }
        viewModel.reachable.observe(viewLifecycleOwner) { show(page) }

        viewModel.appliedOtherwise.observe(viewLifecycleOwner) { count ->
            if (count > 0) page.refresh()
        }

        // Nothing the node reports has changed, so a switch is put back to what
        // it reports and taken out of waiting, and the page says what went wrong.
        viewModel.failedWrites.observe(viewLifecycleOwner) { show(page) }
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
