
package com.linkiing.test.tool.adapter

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.linkiing.ble.BLEDevice
import com.linkiing.ble.api.BLEScanner
import com.linkiing.test.tool.R
import com.linkiing.test.tool.databinding.BleDevListItemBinding

class BleListAdapter(private var context: Context) :
    RecyclerView.Adapter<BleListAdapter.MyHolder>() {

    val devList = mutableListOf<BLEDevice>()

    private var sortTime = 0L
    // 记录上一次通知给 RecyclerView 的列表大小，用于判断是否有新设备加入或移除
    private var lastNotifiedSize = -1
    private var btListener: (BLEDevice) -> Unit = {}
    private var itemListener: (BLEDevice) -> Unit = {}

    init {
        // 初始化时直接触发一次更新，确保数据同步
        update()
    }

    /**
     * 更新列表数据
     * 采用增量合并策略，避免全量清空导致的 UI 闪烁和数据丢失
     */
    fun update() {
        // 1. 保存旧列表快照用于 DiffUtil 对比
        val oldSnapshot = ArrayList(devList)

        // 2. 增量合并新扫描到的设备
        addDevList()

        // 3. 排序并刷新 UI
        sortItem {
            dispatchUpdates(oldSnapshot, devList)
        }
    }

    /**
     * 清空列表
     */
    fun clearItem() {
        BLEScanner.getInstance().devListClear()
        devList.clear()
        devList.addAll(BLEScanner.getInstance().allDevList)
        lastNotifiedSize = devList.size
        notifyDataSetChanged()
    }

    fun setOnBtListener(btListener: (BLEDevice) -> Unit) {
        this.btListener = btListener
    }

    fun setOnItemListener(itemListener: (BLEDevice) -> Unit) {
        this.itemListener = itemListener
    }

    /**
     * 增量合并设备列表
     * 如果设备已存在则更新信息，不存在则添加，避免全量 clear 导致 RecyclerView 状态重置
     */
    private fun addDevList() {
        val scannerList = BLEScanner.getInstance().allDevList
        scannerList.forEach { newDev ->
            val index = devList.indexOfFirst { it.deviceMac == newDev.deviceMac }
            if (index == -1) {
                // 新设备，直接添加
                devList.add(newDev)
            } else {
                // 已存在设备，原地更新对象引用，保持位置稳定（除非后续排序改变）
                devList[index] = newDev
            }
        }
    }

    /**
     * 排序逻辑
     * 增加列表大小变化判断，确保新设备加入时能立即触发排序和刷新
     */
    private fun sortItem(endListener: () -> Unit) {
        val time = System.currentTimeMillis()
        // 条件：超过300ms 或 列表大小发生变化 或 首次加载
        val listSizeChanged = devList.size != lastNotifiedSize
        if (time - sortTime > 300L || listSizeChanged || (itemCount == 0 && devList.isNotEmpty())) {
            // 按信号强度降序排列
            devList.sortByDescending { it.rssi }
            // 已连接设备置顶
            connectDevTop()

            sortTime = time
            lastNotifiedSize = devList.size
            endListener()
        }
    }

    /**
     * 将已连接的设备移动到列表顶部
     */
    private fun connectDevTop() {
        val listConnectedDev = mutableListOf<BLEDevice>()
        val iterator = devList.iterator()
        while (iterator.hasNext()) {
            val device = iterator.next()
            if (device.isConnected) {
                iterator.remove()
                listConnectedDev.add(device)
            }
        }
        // 将已连接设备插入到列表头部
        devList.addAll(0, listConnectedDev)
    }

    /**
     * 使用 DiffUtil 进行局部刷新
     * 仅重绘发生变化的 Item，提升性能并减少闪烁
     */
    private fun dispatchUpdates(oldList: List<BLEDevice>, newList: List<BLEDevice>) {
        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldList.size

            override fun getNewListSize(): Int = newList.size

            // 唯一标识：MAC 地址
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return oldList[oldItemPosition].deviceMac == newList[newItemPosition].deviceMac
            }

            // 内容是否变化：RSSI、连接状态、名称
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = oldList[oldItemPosition]
                val new = newList[newItemPosition]
                return old.rssi == new.rssi &&
                        old.isConnected == new.isConnected &&
                        old.deviceName == new.deviceName
            }
        })
        diffResult.dispatchUpdatesTo(this)
    }

    override fun getItemCount(): Int {
        return devList.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MyHolder {
        return MyHolder(BleDevListItemBinding.inflate(LayoutInflater.from(context), parent, false))
    }

    override fun onBindViewHolder(holder: MyHolder, position: Int) {
        val data = devList[position]
        myHolderBind(holder, data)
    }

    /**
     * 绑定数据到视图
     */
    private fun myHolderBind(holder: MyHolder, data: BLEDevice) {
        // 设置设备名称及颜色
        if (data.deviceName.isNullOrEmpty()) {
            holder.binding.tvDevName.text = "Null"
            holder.binding.tvDevName.setTextColor(
                ContextCompat.getColor(context, R.color.color_gray_)
            )
        } else {
            holder.binding.tvDevName.text = data.deviceName
            holder.binding.tvDevName.setTextColor(
                ContextCompat.getColor(context, R.color.text_color)
            )
        }

        holder.binding.tvMac.text = data.deviceMac
        holder.binding.tvRiss.text = data.rssi.toString()

        // 设置连接状态及按钮样式
        if (data.isConnected) {
            holder.binding.tvBleStatus.text = context.getString(R.string.connection_success)
            holder.binding.tvBleStatus.setTextColor(
                ContextCompat.getColor(context, R.color.color_green)
            )
            holder.binding.btConnect.setBackgroundResource(R.drawable.shape_round_bt_bg1)
            holder.binding.btConnect.setTextColor(
                ContextCompat.getColor(context, R.color.color_red)
            )
            holder.binding.btConnect.text = context.getString(R.string.text_disconnect)
        } else {
            holder.binding.tvBleStatus.text = context.getString(R.string.connection_dis)
            holder.binding.tvBleStatus.setTextColor(ContextCompat.getColor(context, R.color.black))
            holder.binding.btConnect.setBackgroundResource(R.drawable.shape_round_bt_bg)
            holder.binding.btConnect.setTextColor(ContextCompat.getColor(context, R.color.white))
            holder.binding.btConnect.text = context.getString(R.string.text_connect)
        }

        // 处理 UUID 显示
        var uuidStr = ""
        for (parcelUuid in data.parcelUuids) {
            val uuidString = parcelUuid.toString()
            if (uuidString.length > 8) {
                val str = uuidString.substring(4, 8)
                uuidStr = if (uuidStr.isEmpty()) {
                    str
                } else {
                    "$uuidStr,$str"
                }
            }
        }
        holder.binding.tvBleUuids.text = if (uuidStr.isEmpty()) "" else "uuids:$uuidStr"

        // 绑定点击事件
        holder.binding.btConnect.setOnClickListener {
            btListener(data)
        }

        holder.binding.rlItem.setOnClickListener {
            itemListener(data)
        }
    }

    class MyHolder(val binding: BleDevListItemBinding) : RecyclerView.ViewHolder(binding.root)
}