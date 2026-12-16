package com.mhrahmankwoshik.chessy.ui.dialog

import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mhrahmankwoshik.chessy.data.OpeningDatabase
import com.mhrahmankwoshik.chessy.data.OpeningFileManager
import com.mhrahmankwoshik.chessy.data.OpeningFolderImport
import com.mhrahmankwoshik.chessy.data.model.PieceColor
import com.mhrahmankwoshik.chessy.data.model.Opening
import com.mhrahmankwoshik.chessy.databinding.DialogOpeningsBinding
import com.mhrahmankwoshik.chessy.ui.TrainingActivity
import com.mhrahmankwoshik.chessy.util.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OpeningsBottomSheet(
    private val onOpeningSelectedToPlay: (Opening) -> Unit
) : BottomSheetDialogFragment() {

    private var _binding: DialogOpeningsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: PreferencesManager
    private lateinit var adapter: OpeningsAdapter

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let(::importFolder)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogOpeningsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = PreferencesManager(requireContext())

        // 1. Opening book toggle
        binding.switchOpeningBook.isChecked = prefs.isOpeningBookEnabled
        updateHeaderSubtitle(binding.switchOpeningBook.isChecked)
        binding.switchOpeningBook.setOnCheckedChangeListener { _, isChecked ->
            prefs.isOpeningBookEnabled = isChecked
            updateHeaderSubtitle(isChecked)
        }

        // 2. Load custom gambits
        val currentOpenings = OpeningDatabase.getOpenings(requireContext())

        // 3. Setup RecyclerView & Adapter
        adapter = OpeningsAdapter(
            allOpenings = currentOpenings,
            initialSelectedIds = prefs.selectedOpeningIds,
            onSelectionChanged = { newSelectedIds ->
                prefs.selectedOpeningIds = newSelectedIds
                updateCounter(newSelectedIds.size)
            },
            onPlayOpening = { opening ->
                onOpeningSelectedToPlay(opening)
                dismiss()
            },
            onEditOpening = { opening ->
                openGambitEditor(opening)
            },
            onTrainOpening = { opening ->
                TrainingActivity.start(requireContext(), opening.id)
            },
            onDeleteOpening = { opening ->
                confirmDeleteOpening(opening)
            }
        )

        binding.rvOpenings.layoutManager = LinearLayoutManager(requireContext())
        binding.rvOpenings.adapter = adapter
        loadCustomBadges(currentOpenings)

        // 4. Update UI State (empty vs list)
        updateListVisibility()

        // 5. Create Gambit buttons
        binding.btnCreateGambit.setOnClickListener {
            openGambitEditor(null)
        }

        binding.btnImportFolder.setOnClickListener { folderPicker.launch(null) }

        binding.btnAddSampleGambit.setOnClickListener {
            val sample = OpeningDatabase.createSampleScotchGambit(requireContext())
            prefs.selectedOpeningIds = prefs.selectedOpeningIds + sample.id
            refreshOpeningsList()
            Toast.makeText(requireContext(), "Added Scotch Gambit example", Toast.LENGTH_SHORT).show()
        }

        // 6. Chip filters
        binding.chipGroupFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            when (checkedIds.first()) {
                binding.chipFilterAll.id -> adapter.applyFilter(OpeningsAdapter.FilterMode.ALL)
                binding.chipFilterWhite.id -> adapter.applyFilter(OpeningsAdapter.FilterMode.WHITE)
                binding.chipFilterBlack.id -> adapter.applyFilter(OpeningsAdapter.FilterMode.BLACK)
            }
        }

        // 7. Select All / Clear All buttons
        binding.btnSelectAll.setOnClickListener {
            adapter.selectAllVisible()
        }

        binding.btnClearAll.setOnClickListener {
            adapter.clearAll()
        }

        // 8. Opening Studio (record lines on the board, train them)
        binding.btnOpenStudio.setOnClickListener {
            TrainingActivity.start(requireContext())
        }

        // 9. Done button
        binding.btnDoneOpenings.setOnClickListener {
            dismiss()
        }
    }

    private fun openGambitEditor(opening: Opening?) {
        OpeningVariationEditorBottomSheet(
            existingOpening = opening,
            onSaved = {
                refreshOpeningsList()
            },
            onDeleted = {
                refreshOpeningsList()
            }
        ).show(parentFragmentManager, OpeningVariationEditorBottomSheet.TAG)
    }

    // region Folder import

    /** Reads every gambit file in [tree] (and its subfolders) and imports them. */
    private fun importFolder(tree: Uri) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            showImportProgress("Reading the folder…")
            val sources = withContext(Dispatchers.IO) {
                runCatching {
                    readFolder(tree) { found ->
                        activity?.runOnUiThread { showImportProgress("Reading the folder… $found found") }
                    }
                }
            }.getOrElse {
                hideImportProgress()
                Toast.makeText(context, "Couldn't read the folder: ${it.message}", Toast.LENGTH_LONG).show()
                return@launch
            }
            if (_binding == null) return@launch
            if (sources.isEmpty()) {
                hideImportProgress()
                Toast.makeText(context, "No .txt gambit files in that folder", Toast.LENGTH_LONG).show()
                return@launch
            }
            showImportProgress("Found ${sources.size} files: pick the ones to import…")
            pickSources(sources.sortedBy { it.path.lowercase() })
        }
    }

    /**
     * Lists the gambit files found, all ticked, so only the ones wanted are imported.
     * Each shows its name, and its path inside the folder when that says more.
     */
    private fun pickSources(sources: List<OpeningFolderImport.Source>) {
        val existing = OpeningDatabase.getOpenings(requireContext())
        val labels = sources.map { source ->
            val name = OpeningFolderImport.nameOf(source)
            val updates = existing.any { it.name.equals(name, ignoreCase = true) }
            buildString {
                append(name)
                if (updates) append("  (updates existing)")
                if (source.path.contains('/') || OpeningFolderImport.nameOf(source.path) != name) {
                    append("\n").append(source.path)
                }
            }
        }.toTypedArray<CharSequence>()
        val checked = BooleanArray(sources.size) { true }

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        fun refreshButtons() {
            val count = checked.count { it }
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.apply {
                text = "Import ($count)"
                isEnabled = count > 0
            }
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)?.text =
                if (count == sources.size) "Select None" else "Select All"
        }

        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Choose gambits to import")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
                refreshButtons()
            }
            .setPositiveButton("Import") { _, _ ->
                continueImport(sources.filterIndexed { i, _ -> checked[i] })
            }
            // Set below, so tapping it doesn't close the dialog
            .setNeutralButton("Select None", null)
            .setNegativeButton("Cancel") { _, _ -> hideImportProgress() }
            .setOnCancelListener { hideImportProgress() }
            .create()
        dialog.setOnShowListener {
            refreshButtons()
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                val select = checked.any { !it }
                checked.fill(select)
                dialog.listView?.let { list ->
                    for (i in sources.indices) list.setItemChecked(i, select)
                }
                refreshButtons()
            }
        }
        dialog.show()
    }

    /** Imports the [sources] picked, asking for a side first if some don't tell theirs. */
    private fun continueImport(sources: List<OpeningFolderImport.Source>) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            showImportProgress("Checking ${sources.size} files…")
            val existing = OpeningDatabase.getOpenings(context)
            val undecided = withContext(Dispatchers.Default) { OpeningFolderImport.undecided(sources, existing) }
            if (_binding == null) return@launch
            if (undecided.isEmpty()) {
                runImport(sources, PieceColor.WHITE)
            } else {
                askSide(sources, undecided)
            }
        }
    }

    /** Asks once which side the new openings whose side nothing tells are for. */
    private fun askSide(sources: List<OpeningFolderImport.Source>, undecided: List<OpeningFolderImport.Source>) {
        val names = undecided.take(MAX_LISTED).joinToString("\n") { "• ${OpeningFolderImport.nameOf(it)}" } +
            if (undecided.size > MAX_LISTED) "\n… and ${undecided.size - MAX_LISTED} more" else ""
        val which = if (undecided.size == 1) "This opening doesn't say" else "These ${undecided.size} openings don't say"
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Which side are they for?")
            .setMessage(
                "$which which side Stockfish plays them as:\n\n$names\n\n" +
                    "Tip: a file or folder name with \"white\" or \"black\" in it, or a line " +
                    "\"# Side: Black\" in the file, decides by itself."
            )
            .setPositiveButton("White") { _, _ -> runImport(sources, PieceColor.WHITE) }
            .setNegativeButton("Black") { _, _ -> runImport(sources, PieceColor.BLACK) }
            .setNeutralButton("Cancel") { _, _ -> hideImportProgress() }
            .setOnCancelListener { hideImportProgress() }
            .show()
    }

    private fun runImport(sources: List<OpeningFolderImport.Source>, defaultSide: PieceColor) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            showImportProgress("Checking the moves in ${sources.size} files…")
            val plan = withContext(Dispatchers.Default) {
                val existing = OpeningDatabase.getOpenings(context)
                var counter = 0L
                val start = System.currentTimeMillis()
                OpeningFolderImport.plan(sources, existing, defaultSide) { name ->
                    val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                    "${slug}_${start + counter++}"
                }
            }
            val total = plan.planned.size
            withContext(Dispatchers.IO) {
                plan.planned.forEachIndexed { index, planned ->
                    activity?.runOnUiThread { showImportProgress("Saving ${index + 1} of $total…", index, total) }
                    OpeningDatabase.saveOpening(context, planned.opening, planned.content)
                }
            }
            // New and updated openings are selected for Stockfish, as when saving one by hand
            prefs.selectedOpeningIds = prefs.selectedOpeningIds + plan.planned.map { it.opening.id }
            if (_binding == null) return@launch
            hideImportProgress()
            refreshOpeningsList()
            showImportSummary(plan)
        }
    }

    private fun showImportSummary(plan: OpeningFolderImport.Plan) {
        val added = plan.planned.count { !it.updates }
        val updated = plan.planned.count { it.updates }
        val message = buildString {
            append("Added $added")
            if (updated > 0) append(", updated $updated")
            append(if (added + updated == 1) " gambit." else " gambits.")
            if (plan.skipped.isNotEmpty()) {
                append("\n\nSkipped ${plan.skipped.size}:\n")
                append(plan.skipped.take(MAX_LISTED).joinToString("\n") { (path, why) -> "• $path: $why" })
                if (plan.skipped.size > MAX_LISTED) append("\n… and ${plan.skipped.size - MAX_LISTED} more")
            }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Folder imported")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    /**
     * Shows the import's progress bar with [text]: moving through [done] of [total] when
     * they're given, otherwise just busy. Import Folder waits meanwhile.
     */
    private fun showImportProgress(text: String, done: Int = 0, total: Int = 0) {
        val b = _binding ?: return
        b.layoutImportProgress.visibility = View.VISIBLE
        b.tvImportProgress.text = text
        b.btnImportFolder.isEnabled = false
        if (total > 0) {
            if (b.progressImport.isIndeterminate) {
                // Switching modes needs the bar hidden for a moment
                b.progressImport.visibility = View.INVISIBLE
                b.progressImport.isIndeterminate = false
                b.progressImport.visibility = View.VISIBLE
            }
            b.progressImport.max = total
            b.progressImport.setProgressCompat(done, true)
        } else if (!b.progressImport.isIndeterminate) {
            b.progressImport.visibility = View.INVISIBLE
            b.progressImport.isIndeterminate = true
            b.progressImport.visibility = View.VISIBLE
        }
    }

    private fun hideImportProgress() {
        val b = _binding ?: return
        b.layoutImportProgress.visibility = View.GONE
        b.btnImportFolder.isEnabled = true
    }

    /**
     * The gambit files in [tree] and its subfolders, with their paths inside it; [onFound]
     * hears how many have been read so far.
     */
    private fun readFolder(tree: Uri, onFound: (Int) -> Unit): List<OpeningFolderImport.Source> {
        val resolver = requireContext().applicationContext.contentResolver
        val sources = mutableListOf<OpeningFolderImport.Source>()
        fun walk(documentId: String, prefix: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            resolver.query(children, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < MAX_DEPTH && !name.startsWith(".")) walk(id, "$prefix$name/", depth + 1)
                    } else if (name.substringAfterLast('.', "").lowercase() in OpeningFolderImport.EXTENSIONS) {
                        if (!cursor.isNull(3) && cursor.getLong(3) > MAX_FILE_BYTES) continue
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        val text = resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: continue
                        sources += OpeningFolderImport.Source("$prefix$name", text)
                        onFound(sources.size)
                    }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), "", 0)
        return sources
    }

    // endregion

    private fun confirmDeleteOpening(opening: Opening) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete ${opening.name}?")
            .setMessage("Are you sure you want to delete this gambit and its variation file?")
            .setPositiveButton("Delete") { _, _ ->
                OpeningDatabase.deleteOpening(requireContext(), opening.id)
                prefs.selectedOpeningIds = prefs.selectedOpeningIds - opening.id
                refreshOpeningsList()
                Toast.makeText(requireContext(), "Deleted ${opening.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshOpeningsList() {
        val updated = OpeningDatabase.getOpenings(requireContext())
        adapter.updateData(updated, prefs.selectedOpeningIds)
        updateListVisibility()
        loadCustomBadges(updated)
    }

    /**
     * Reads every opening's variation file on a background thread to see which have
     * their own lines. Doing this while binding rows read and parsed files on the main
     * thread as the list scrolled, which froze it with many openings.
     */
    private fun loadCustomBadges(openings: List<Opening>) {
        val context = requireContext().applicationContext
        val snapshot = openings.toList()
        viewLifecycleOwner.lifecycleScope.launch {
            val ids = withContext(Dispatchers.IO) {
                snapshot.filter { OpeningFileManager.hasCustomPaths(context, it) }
                    .mapTo(HashSet()) { it.id }
            }
            if (_binding != null) adapter.setCustomIds(ids)
        }
    }

    private fun updateListVisibility() {
        val openings = OpeningDatabase.getOpenings(requireContext())
        if (openings.isEmpty()) {
            binding.layoutEmptyState.visibility = View.VISIBLE
            binding.rvOpenings.visibility = View.GONE
            binding.layoutSelectionControls.visibility = View.GONE
        } else {
            binding.layoutEmptyState.visibility = View.GONE
            binding.rvOpenings.visibility = View.VISIBLE
            binding.layoutSelectionControls.visibility = View.VISIBLE
        }
        updateCounter(adapter.getSelectedIds().size)
    }

    private fun updateCounter(count: Int) {
        binding.tvSelectedCounter.text = when (count) {
            0 -> "No gambits selected (Stockfish evaluates freely)"
            1 -> "1 gambit selected for Stockfish"
            else -> "$count gambits selected for Stockfish"
        }
    }

    private fun updateHeaderSubtitle(isEnabled: Boolean) {
        binding.tvOpeningHeaderSubtitle.text = if (isEnabled) {
            "Create and select gambits Stockfish will play against you"
        } else {
            "Opening book disabled. Stockfish evaluates freely."
        }
    }

    override fun onResume() {
        super.onResume()
        // Lines recorded in the Opening Studio change the list while this sheet is open
        if (::adapter.isInitialized) refreshOpeningsList()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "OpeningsBottomSheet"

        /** Names listed in a dialog before "… and N more". */
        private const val MAX_LISTED = 12

        /** Subfolder levels read below the chosen folder. */
        private const val MAX_DEPTH = 3

        /** Larger files aren't gambit files. */
        private const val MAX_FILE_BYTES = 1_000_000L
    }
}
