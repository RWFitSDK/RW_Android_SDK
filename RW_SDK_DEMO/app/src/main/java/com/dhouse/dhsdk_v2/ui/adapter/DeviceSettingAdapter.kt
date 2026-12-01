package com.dhouse.dhsdk_v2.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.dhouse.dhsdk_v2.databinding.ItemDeviceSettingBinding
import com.dhouse.dhsdk_v2.demo.DemoSettingItem

class DeviceSettingAdapter(
    private val onClick: (DemoSettingItem) -> Unit,
    private val onToggle: (DemoSettingItem, Boolean) -> Unit
) :
    RecyclerView.Adapter<DeviceSettingAdapter.Holder>() {
    private val items = mutableListOf<DemoSettingItem>()

    fun submit(newItems: List<DemoSettingItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        return Holder(ItemDeviceSettingBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(private val binding: ItemDeviceSettingBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: DemoSettingItem) {
            binding.settingIcon.text = item.title.take(1)
            binding.settingTitle.text = item.title
            binding.settingSubtitle.text = item.subtitle
            binding.settingValue.text = item.valueText
            val expanded = item.id == "composite_measurement"
            val hasSwitch = item.switchChecked != null
            binding.settingSubtitle.visibility = if (expanded) View.GONE else View.VISIBLE
            binding.settingValue.visibility = if (expanded || hasSwitch) View.GONE else View.VISIBLE
            binding.settingArrow.visibility = if (hasSwitch) View.GONE else View.VISIBLE
            binding.settingSwitch.setOnCheckedChangeListener(null)
            binding.settingSwitch.visibility = if (hasSwitch) View.VISIBLE else View.GONE
            binding.settingSwitch.isChecked = item.switchChecked == true
            binding.settingSwitch.isEnabled = item.switchEnabled
            binding.settingSwitch.contentDescription = item.title
            binding.settingSwitch.setOnCheckedChangeListener { button, checked ->
                button.isEnabled = false
                onToggle(item, checked)
            }
            binding.settingExpandedValue.visibility = if (expanded) View.VISIBLE else View.GONE
            binding.settingExpandedValue.text = if (expanded) item.valueText else null
            binding.root.setOnClickListener {
                if (hasSwitch) {
                    if (binding.settingSwitch.isEnabled) binding.settingSwitch.toggle()
                } else onClick(item)
            }
        }
    }
}
