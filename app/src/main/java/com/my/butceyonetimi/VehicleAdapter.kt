package com.my.butceyonetimi

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ItemVehicleBinding
import java.text.DecimalFormat
import java.util.Locale

class VehicleAdapter(
    private val onVehicleClick: (Vehicle) -> Unit,
    private val onVehicleLongClick: (Vehicle) -> Unit = {},
    private val onSelectionToggle: (Vehicle) -> Unit = {}
) : ListAdapter<Vehicle, VehicleAdapter.VehicleViewHolder>(VehicleDiffCallback()) {

    private var isSelectionMode = false
    private var selectedIds = setOf<Int>()

    fun setSelectionState(selectionMode: Boolean, selected: Set<Int>) {
        isSelectionMode = selectionMode
        selectedIds = selected
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VehicleViewHolder {
        val binding = ItemVehicleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VehicleViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VehicleViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VehicleViewHolder(private val binding: ItemVehicleBinding) : RecyclerView.ViewHolder(binding.root) {
        private val symbols = java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")).apply {
            groupingSeparator = '.'
        }
        private val decimalFormat = java.text.DecimalFormat("#,###", symbols)

        fun bind(vehicle: Vehicle) {
            binding.tvVehicleName.text = vehicle.name
            binding.tvVehiclePlate.text = vehicle.plate
            binding.tvVehicleDetails.text = buildString {
                if (!vehicle.brand.isNullOrEmpty()) append("${vehicle.brand}-")
                if (!vehicle.model.isNullOrEmpty()) append("${vehicle.model}-")
                if (vehicle.year != null) append(vehicle.year)
            }.removeSuffix("-")
            
            binding.tvVehicleEmoji.text = when(vehicle.vehicleType) {
                "Otomobil" -> "🚗"
                "Motosiklet" -> "🏍️"
                "Minibüs" -> "🚐"
                "Kamyonet" -> "🛻"
                "Kamyon" -> "🚛"
                "Otobüs" -> "🚌"
                else -> "🚗"
            }

            val formattedMileage = try {
                decimalFormat.format(vehicle.currentMileage)
            } catch (e: Exception) {
                vehicle.currentMileage.toString()
            }
            binding.tvVehicleMileage.text = "$formattedMileage KM"

            // Yakıt Bilgisi
            if (!vehicle.fuelType.isNullOrEmpty()) {
                binding.tvVehicleFuel.visibility = View.VISIBLE
                binding.tvVehicleFuel.text = vehicle.fuelType
            } else {
                binding.tvVehicleFuel.visibility = View.GONE
            }

            // Selection CheckBox handling
            binding.cbSelection.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
            binding.cbSelection.setOnCheckedChangeListener(null)
            binding.cbSelection.isChecked = selectedIds.contains(vehicle.id)
            binding.cbSelection.setOnCheckedChangeListener { _, _ ->
                onSelectionToggle(vehicle)
            }

            binding.root.setOnClickListener {
                if (isSelectionMode) {
                    onSelectionToggle(vehicle)
                } else {
                    onVehicleClick(vehicle)
                }
            }

            binding.root.setOnLongClickListener {
                onVehicleLongClick(vehicle)
                true
            }
        }
    }

    class VehicleDiffCallback : DiffUtil.ItemCallback<Vehicle>() {
        override fun areItemsTheSame(oldItem: Vehicle, newItem: Vehicle): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Vehicle, newItem: Vehicle): Boolean = oldItem == newItem
    }
}
