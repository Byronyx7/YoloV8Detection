package com.example.yolov8detection

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExportActivity : AppCompatActivity() {

    private lateinit var filesRecyclerView: RecyclerView
    private lateinit var emptyText: TextView
    private val filesList = mutableListOf<File>()

    private lateinit var startDateButton: Button
    private lateinit var endDateButton: Button
    private lateinit var exportButton: Button
    private lateinit var showMoreButton: Button
    private var displayLimit = 100
    private var fullList: List<FilePair> = emptyList()

    private var startDate: Long = 0
    private var endDate: Long = Long.MAX_VALUE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_export)

        filesRecyclerView = findViewById(R.id.filesRecyclerView)
        emptyText = findViewById(R.id.emptyText)
        startDateButton = findViewById(R.id.startDateButton)
        endDateButton = findViewById(R.id.endDateButton)
        exportButton = findViewById(R.id.exportButton)
        showMoreButton = findViewById(R.id.showMoreButton)
        filesRecyclerView.layoutManager = LinearLayoutManager(this)
        filesRecyclerView.adapter = PairAdapter(pairedList)

        // Initially load all files
        updateFilesListByDate()

        // Date pickers
        startDateButton.setOnClickListener { pickDate(true) }
        endDateButton.setOnClickListener { pickDate(false) }

        // Export ZIP
        exportButton.setOnClickListener { exportAllPairsAsZip() }

    }

    private fun pickDate(isStart: Boolean) {
        val calendar = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                calendar.set(year, month, dayOfMonth, 0, 0, 0)
                if (isStart) {
                    startDate = calendar.timeInMillis
                    startDateButton.text =
                        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(startDate))
                } else {
                    calendar.set(Calendar.HOUR_OF_DAY, 23)
                    calendar.set(Calendar.MINUTE, 59)
                    calendar.set(Calendar.SECOND, 59)
                    endDate = calendar.timeInMillis
                    endDateButton.text =
                        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(endDate))
                }

                // Update RecyclerView whenever dates change
                updateFilesListByDate()
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).show()
    }


    data class FilePair(
        val baseName: String,
        val jpg: File?,
        val csv: File?
    )

    private val pairedList = mutableListOf<FilePair>()

    private fun updateFilesListByDate() {
        val dir = StorageManager.getStorageDirectory(this)
        val allFiles = dir.listFiles() ?: return

        val tempMap = mutableMapOf<String, FilePair>()

        for (file in allFiles) {
            if (!file.name.endsWith(".jpg") && !file.name.endsWith(".csv")) continue
            if (file.lastModified() !in startDate..endDate) continue

            val base = file.name.substringBeforeLast(".")
            val existing = tempMap[base]

            val newPair = when {
                file.name.endsWith(".jpg") -> FilePair(base, file, existing?.csv)
                else -> FilePair(base, existing?.jpg, file)
            }

            tempMap[base] = newPair
        }

        // Store full file list
        fullList = tempMap.values.sortedByDescending {
            maxOf(it.jpg?.lastModified() ?: 0, it.csv?.lastModified() ?: 0)
        }

        pairedList.clear()
        pairedList.addAll(fullList)

        emptyText.visibility = if (fullList.isEmpty()) View.VISIBLE else View.GONE

        // ============================
        // APPLY PAGINATION (100 ITEMS)
        // ============================
        val limitedList = fullList.take(displayLimit)
        filesRecyclerView.adapter = PairAdapter(limitedList)

        // Show button only if more items exist
        showMoreButton.visibility =
            if (displayLimit < fullList.size) View.VISIBLE else View.GONE

        // Button press → load 100 more items
        showMoreButton.setOnClickListener {
            displayLimit += 100
            updateFilesListByDate()   // refresh with new limit
        }
    }


    inner class PairAdapter(private val pairs: List<FilePair>) :
        RecyclerView.Adapter<PairAdapter.PairViewHolder>() {

        inner class PairViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.fileName)
            val date: TextView = view.findViewById(R.id.fileDate)

            // Single export button with dropdown
            val exportButton: Button = view.findViewById(R.id.btnExport)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PairViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_file, parent, false)
            return PairViewHolder(view)
        }

        override fun onBindViewHolder(holder: PairViewHolder, position: Int) {
            val item = pairs[position]

            holder.title.text = item.baseName

            val dateMillis = item.jpg?.lastModified()
                ?: item.csv?.lastModified()
                ?: 0L

            holder.date.text = SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss",
                Locale.getDefault()
            ).format(Date(dateMillis))

            // Export button dropdown
            holder.exportButton.setOnClickListener { view ->
                val popup = PopupMenu(view.context, view)
                popup.menuInflater.inflate(R.menu.export_menu, popup.menu)

                popup.setOnMenuItemClickListener { menuItem ->
                    when (menuItem.itemId) {
                        R.id.export_jpg -> {
                            if (item.jpg == null) showToast("No JPG available")
                            else shareSingleFile(item.jpg)
                            true
                        }
                        R.id.export_csv -> {
                            if (item.csv == null) showToast("No CSV available")
                            else shareSingleFile(item.csv)
                            true
                        }
                        R.id.export_both -> {
                            if (item.jpg == null || item.csv == null) showToast("Both JPG and CSV required")
                            else exportPairAsZip(item)
                            true
                        }
                        else -> false
                    }
                }
                popup.show()
            }
        }

        override fun getItemCount(): Int = pairs.size
    }

    private fun shareSingleFile(file: File) {
        val uri = FileProvider.getUriForFile(
            this, "$packageName.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (file.extension == "jpg") "image/*" else "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share file"))
    }
    private fun exportPairAsZip(item: FilePair) {
        val zipName = "${item.baseName}_pair.zip"
        val outFile = File(cacheDir, zipName)

        try {
            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                item.jpg?.let { jpg ->
                    FileInputStream(jpg).use {
                        zos.putNextEntry(ZipEntry(jpg.name))
                        it.copyTo(zos)
                        zos.closeEntry()
                    }
                }

                item.csv?.let { csv ->
                    FileInputStream(csv).use {
                        zos.putNextEntry(ZipEntry(csv.name))
                        it.copyTo(zos)
                        zos.closeEntry()
                    }
                }
            }

            val uri = FileProvider.getUriForFile(
                this, "$packageName.fileprovider", outFile
            )

            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(Intent.createChooser(intent, "Share JPG+CSV ZIP"))

        } catch (e: Exception) {
            e.printStackTrace()
            showToast("Failed to export pair")
        }
    }
    private fun exportAllPairsAsZip() {
        if (pairedList.isEmpty()) {
            showToast("No pairs to export")
            return
        }

        val zipName = "all_pairs_${SimpleDateFormat("yyMMdd_HHmmss", Locale.getDefault()).format(Date())}.zip"
        val outFile = File(cacheDir, zipName)

        try {
            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                for (item in pairedList) {
                    item.jpg?.let { jpg ->
                        FileInputStream(jpg).use {
                            zos.putNextEntry(ZipEntry(jpg.name))
                            it.copyTo(zos)
                            zos.closeEntry()
                        }
                    }
                    item.csv?.let { csv ->
                        FileInputStream(csv).use {
                            zos.putNextEntry(ZipEntry(csv.name))
                            it.copyTo(zos)
                            zos.closeEntry()
                        }
                    }
                }
            }

            val uri = FileProvider.getUriForFile(
                this, "$packageName.fileprovider", outFile
            )

            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(Intent.createChooser(intent, "Share all pairs ZIP"))

        } catch (e: Exception) {
            e.printStackTrace()
            showToast("Failed to export all pairs")
        }
    }

    private fun showToast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
