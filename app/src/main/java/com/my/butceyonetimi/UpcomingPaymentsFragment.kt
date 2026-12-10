package com.my.butceyonetimi

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.my.butceyonetimi.databinding.FragmentUpcomingPaymentsBinding
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class UpcomingPaymentsFragment : Fragment() {

    private var _binding: FragmentUpcomingPaymentsBinding? = null
    private val binding get() = _binding!!

    private val paymentViewModel: PaymentViewModel by viewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentUpcomingPaymentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val adapter = UpcomingPaymentListAdapter(sharedViewModel, viewLifecycleOwner)
        binding.recyclerviewUpcoming.adapter = adapter
        binding.recyclerviewUpcoming.layoutManager = LinearLayoutManager(context)
        binding.recyclerviewUpcoming.itemAnimator = null

        sharedViewModel.upcomingDays.observe(viewLifecycleOwner) { days ->
            val currentTime = System.currentTimeMillis()
            val filterTime = currentTime + (days.toLong() * 24 * 60 * 60 * 1000)
            
            paymentViewModel.getUpcomingPaymentsInRange(currentTime, filterTime).observe(viewLifecycleOwner) { payments ->
                payments?.let { adapter.submitList(it) }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}


