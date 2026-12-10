package com.my.butceyonetimi

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ItemVehicleTransactionBinding
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.*

class VehicleTransactionAdapter(
    private val onItemClick: (Any) -> Unit,
    private val onItemLongClick: (Any) -> Unit = {},
    private val onSelectionToggle: (Any) -> Unit = {}
) : ListAdapter<Any, VehicleTransactionAdapter.TransactionViewHolder>(TransactionDiffCallback()) {

    private val sdf = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
    private val dateTimeSdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("tr", "TR"))
    private val currencyFormat = DecimalFormat("#,##0.00 ₺", DecimalFormatSymbols(Locale("tr", "TR")))
    private val mileageFormat = DecimalFormat("#,### KM", DecimalFormatSymbols(Locale("tr", "TR")))
    private val kmFormat = DecimalFormat("#,###", DecimalFormatSymbols(Locale("tr", "TR")))
    private var vehicleMap: Map<Int, String> = emptyMap()
    private var isSelectionMode = false
    private var selectedIds = setOf<Int>()

    fun setSelectionState(selectionMode: Boolean, selected: Set<Int>) {
        isSelectionMode = selectionMode
        selectedIds = selected
        notifyDataSetChanged()
    }

    fun updateVehicleMap(map: Map<Int, String>) {
        vehicleMap = map
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TransactionViewHolder {
        val binding = ItemVehicleTransactionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return TransactionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: TransactionViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class TransactionViewHolder(private val binding: ItemVehicleTransactionBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: Any) {
            val plate = vehicleMap[when(item) {
                is VehicleMaintenance -> item.vehicleId
                is VehicleExpense -> item.vehicleId
                is VehicleServiceReminder -> item.vehicleId
                else -> -1
            }] ?: ""

            binding.tvTransactionPlate.visibility = if (plate.isNotEmpty()) View.VISIBLE else View.GONE
            binding.tvTransactionPlate.text = plate

            when (item) {
                is VehicleMaintenance -> {
                    binding.tvTransactionDesc.text = item.description
                    binding.tvTransactionDate.text = sdf.format(Date(item.date))
                    binding.tvTransactionExtra.text = mileageFormat.format(item.mileage)
                    
                    val valueBuilder = StringBuilder()
                    valueBuilder.append(currencyFormat.format(item.cost))
                    
                    item.nextMaintenanceMileage?.let { nextKm ->
                        val remainingKm = nextKm - item.mileage
                        if (remainingKm > 0) {
                            valueBuilder.append("\n")
                            valueBuilder.append("${kmFormat.format(remainingKm)} KM kaldı")
                        }
                    }
                    
                    binding.tvTransactionValue.text = valueBuilder.toString()
                    binding.tvTransactionIcon.text = "🛠️"
                    binding.viewTransactionTypeBg.background?.setTint(0xFF2196F3.toInt()) // Blue
                }
                is VehicleExpense -> {
                    binding.tvTransactionDesc.text = item.description
                    binding.tvTransactionDate.text = sdf.format(Date(item.date))
                    val categoryInfo = item.category ?: "Araç Gideri"
                    binding.tvTransactionExtra.text = categoryInfo
                    binding.tvTransactionValue.text = currencyFormat.format(item.amount)
                    
                    if (item.maintenanceId != null) {
                        binding.tvTransactionIcon.text = "🛠️"
                        binding.viewTransactionTypeBg.background?.setTint(0xFF2196F3.toInt()) // Bakım rengi (Mavi)
                    } else {
                        binding.tvTransactionIcon.text = "💸"
                        binding.viewTransactionTypeBg.background?.setTint(0xFF4CAF50.toInt()) // Gider rengi (Yeşil - Modern)
                    }
                }
                is VehicleServiceReminder -> {
                    binding.tvTransactionDesc.text = item.serviceName
                    binding.tvTransactionDate.text = "Son Tarih: ${dateTimeSdf.format(Date(item.expiryDate))}"
                    binding.tvTransactionExtra.text = "${item.reminderDays} gün önce hatırlat"
                    
                    binding.tvTransactionValue.text = if (item.isCompleted) {
                        "Tamamlandı"
                    } else {
                        val calNow = Calendar.getInstance()
                        val calExpiry = Calendar.getInstance().apply { timeInMillis = item.expiryDate }
                        
                        val d1 = Calendar.getInstance().apply {
                            set(calNow.get(Calendar.YEAR), calNow.get(Calendar.MONTH), calNow.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        val d2 = Calendar.getInstance().apply {
                            set(calExpiry.get(Calendar.YEAR), calExpiry.get(Calendar.MONTH), calExpiry.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        
                        val diff = d2 - d1
                        val days = (diff / (24 * 60 * 60 * 1000)).toInt()
                        when {
                            days > 0 -> "$days gün kaldı"
                            days == 0 -> "Bugün son!"
                            else -> "${Math.abs(days)} gün geçti"
                        }
                    }

                    binding.tvTransactionIcon.text = "📅"
                    binding.viewTransactionTypeBg.background?.setTint(0xFF9C27B0.toInt()) // Purple
                }
            }

            // Selection CheckBox handling
            val itemId = when (item) {
                is VehicleMaintenance -> item.id
                is VehicleExpense -> item.id
                is VehicleServiceReminder -> item.id
                else -> -1
            }
            binding.cbSelection.visibility = if (isSelectionMode) android.view.View.VISIBLE else android.view.View.GONE
            binding.cbSelection.setOnCheckedChangeListener(null)
            binding.cbSelection.isChecked = selectedIds.contains(itemId)
            binding.cbSelection.setOnCheckedChangeListener { _, _ ->
                onSelectionToggle(item)
            }

            binding.root.setOnClickListener {
                if (isSelectionMode) {
                    onSelectionToggle(item)
                } else {
                    onItemClick(item)
                }
            }

            binding.root.setOnLongClickListener {
                onItemLongClick(item)
                true
            }
        }
    }

    class TransactionDiffCallback : DiffUtil.ItemCallback<Any>() {
        override fun areItemsTheSame(oldItem: Any, newItem: Any): Boolean {
            return when {
                oldItem is VehicleMaintenance && newItem is VehicleMaintenance -> oldItem.id == newItem.id
                oldItem is VehicleExpense && newItem is VehicleExpense -> oldItem.id == newItem.id
                oldItem is VehicleServiceReminder && newItem is VehicleServiceReminder -> oldItem.id == newItem.id
                else -> false
            }
        }
        override fun areContentsTheSame(oldItem: Any, newItem: Any): Boolean {
            return when {
                oldItem is VehicleMaintenance && newItem is VehicleMaintenance -> oldItem == newItem
                oldItem is VehicleExpense && newItem is VehicleExpense -> oldItem == newItem
                oldItem is VehicleServiceReminder && newItem is VehicleServiceReminder -> oldItem == newItem
                else -> false
            }
        }
    }
}
