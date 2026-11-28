package com.mlevngr.inknote

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import androidx.core.text.inSpans
import com.mlevngr.inknote.plugins.LineDiff
import com.mlevngr.inknote.plugins.PluginSelection
import com.mlevngr.inknote.plugins.PluginSelectionRange
import com.mlevngr.mote.plugin.api.PluginSelectionMode
import android.content.pm.PackageManager
import androidx.activity.result.PickVisualMediaRequest
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.ComponentName
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Menu
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.mlevngr.inknote.appearance.SkinnableActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.getSystemService
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mlevngr.inknote.assets.AssetIntents
import com.mlevngr.inknote.assets.NoteWorkspace
import com.mlevngr.inknote.appearance.AppearancePreferences
import com.mlevngr.inknote.library.NoteLibrary
import com.mlevngr.inknote.library.NoteLibrary.FolderLocation
import com.mlevngr.inknote.markdown.MarkdownDocument
import com.mlevngr.inknote.markdown.MarkdownBlockStyle
import com.mlevngr.inknote.markdown.MarkdownEditResult
import com.mlevngr.inknote.markdown.MarkdownEditEngine
import com.mlevngr.inknote.markdown.MarkdownHistory
import com.mlevngr.inknote.markdown.MarkdownHistoryKind
import com.mlevngr.inknote.markdown.MarkdownHistoryState
import com.mlevngr.inknote.markdown.MarkdownAssetParser
import com.mlevngr.inknote.markdown.PdfPageNotes
import com.mlevngr.inknote.ui.HybridNoteAdapter
import com.mlevngr.inknote.ui.HybridRowFactory
import com.mlevngr.inknote.ui.ImeBackTextInputEditText
import com.mlevngr.inknote.ui.NoteCanvasZoomLayout
import com.mlevngr.inknote.ui.NoteViewportAnchor
import com.mlevngr.inknote.ui.NoteLayoutManager
import com.mlevngr.inknote.ui.PreviewRowFactory
import com.mlevngr.inknote.ui.SystemBarInsets
import com.mlevngr.inknote.plugins.DiscoveredPlugin
import com.mlevngr.inknote.plugins.MotePluginHost
import com.mlevngr.inknote.plugins.PluginApprovalStore
import com.mlevngr.inknote.plugins.PluginDocumentGuard
import com.mlevngr.inknote.plugins.PluginCapabilityLabels
import com.mlevngr.inknote.plugins.PluginResultGate
import com.mlevngr.inknote.storage.SharedStorageManager
import com.mlevngr.mote.plugin.api.PluginAction
import com.mlevngr.mote.plugin.api.PluginCapability
import com.mlevngr.mote.plugin.api.PluginContract
import com.mlevngr.mote.plugin.api.PluginDescriptor
import com.mlevngr.mote.plugin.api.PluginError
import com.mlevngr.mote.plugin.api.PluginRequest
import com.mlevngr.mote.plugin.api.PluginResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class EditorActivity : SkinnableActivity() {
    private lateinit var library: NoteLibrary
    private lateinit var folderLocation: FolderLocation
    private lateinit var workspace: NoteWorkspace
    private lateinit var document: MarkdownDocument
    private lateinit var noteAdapter: HybridNoteAdapter
    private lateinit var rowFactory: HybridRowFactory
    private lateinit var recyclerView: RecyclerView
    private lateinit var modeButton: AppCompatImageButton
    private lateinit var undoButton: AppCompatImageButton
    private lateinit var redoButton: AppCompatImageButton
    private lateinit var titleInput: ImeBackTextInputEditText
    private lateinit var markdownToolbar: View
    private lateinit var headingButton: MaterialButton
    private lateinit var pluginButton: AppCompatImageButton
    private lateinit var pluginHost: MotePluginHost
    private lateinit var history: MarkdownHistory
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val renderRevision = AtomicInteger()
    private var viewportGeneration = 0
    private var followActiveEditor = false
    private var displayedLines: List<String> = emptyList()
    private var mode = EditorMode.Read
    private var activeLine: Int? = null
    private var lastActiveLine = 0
    private var saveTask: Runnable? = null
    private var deleteRefreshTask: Runnable? = null
    private var previewScaleTask: Runnable? = null
    private var availablePlugins: List<DiscoveredPlugin> = emptyList()
    private val pluginSessionId = UUID.randomUUID().toString()
    private val pluginResultGate = PluginResultGate(pluginSessionId)
    private var activePluginRequestId: String? = null
    private var activePluginId: String? = null
    private var pluginProgressDialog: androidx.appcompat.app.AlertDialog? = null
    private var noteName = ""
    private var pendingAssetTransfer: AssetTransfer? = null
    private val workspaceLock = Any()

    /** Last note.md content this editor read or wrote; guarded by [workspaceLock]. */
    private var persistedMarkdown: String? = null

    /**
     * Bumped whenever the document is replaced from disk, so saves captured from the previous
     * document are dropped instead of overwriting the reloaded content. Written on the main
     * thread while holding [workspaceLock].
     */
    @Volatile private var documentGeneration = 0
    private var hasStarted = false
    private var noteRemovedExternally = false

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            importAssets(uris)
        }
    private val pickMedia =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICKED_MEDIA)) { uris ->
            importAssets(uris)
        }
    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val capture = pendingCapture ?: return@registerForActivityResult
        pendingCapture = null
        if (saved && capture.length() > 0) {
            importAssets(listOf(cameraUri(capture)), onFinished = { capture.delete() })
        } else {
            capture.delete()
        }
    }

    /** Camera output waiting to be copied into the note; survives process death for camera apps. */
    private var pendingCapture: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearancePreferences(this).applyTheme(this)
        super.onCreate(savedInstanceState)
        pendingCapture = savedInstanceState?.getString(STATE_PENDING_CAPTURE)?.let(::File)
        setContentView(R.layout.activity_editor)
        SystemBarInsets.install(
            findViewById(R.id.app_root),
            avoidIme = true,
            onInsetsChanged = {
                if (::recyclerView.isInitialized && ::noteAdapter.isInitialized) {
                    ensureActiveEditorVisible()
                }
            }
        )

        noteName = intent.getStringExtra(EXTRA_NOTE_NAME)
            ?.takeIf(String::isNotBlank)
            ?: run {
                finish()
                return
            }
        folderLocation = FolderLocation(
            intent.getStringArrayListExtra(EXTRA_FOLDER_NAMES).orEmpty().toList()
        )
        library = NoteLibrary(this)
        val initialState = runCatching {
            NoteWorkspace(this, folderLocation, noteName).let {
                val markdown = it.load(DEFAULT_NOTE)
                persistedMarkdown = markdown
                it to MarkdownDocument.parse(markdown)
            }
        }.getOrElse {
            Toast.makeText(
                this,
                getString(R.string.open_failed, it.message ?: getString(R.string.unknown_error)),
                Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }
        workspace = initialState.first
        document = initialState.second
        history = MarkdownHistory(
            MarkdownHistoryState(document.markdown(), 0, 0, 0)
        )
        rowFactory = HybridRowFactory(PreviewRowFactory(workspace))
        noteAdapter = HybridNoteAdapter(
            context = this,
            onActivate = ::activateLine,
            onPreviewDoubleTap = ::enterEditModeAt,
            onToggleTask = ::toggleTask,
            onLineChanged = ::updateLine,
            onSplitLine = ::splitLine,
            onMultilineInput = ::replaceLineFromEditor,
            onMergeWithPrevious = ::mergeWithPrevious,
            onDeleteImage = ::deleteImageFromEditor,
            onAssetActions = ::showAssetActions,
            onOpenAsset = ::openAsset,
            onAddPdfPageNote = ::addPdfPageNote,
            onPasteAt = ::showPasteAt,
            onPasteAtBoundary = ::showPasteAtBoundary,
            onAppendAtEnd = ::appendLineAtEnd,
            onBackFromIme = ::handleBackNavigation
        )
        findViewById<NoteCanvasZoomLayout>(R.id.note_canvas).onScaleChanged = { scale ->
            previewScaleTask?.let(main::removeCallbacks)
            previewScaleTask = Runnable {
                previewScaleTask = null
                noteAdapter.setCanvasScale(scale)
            }.also { main.postDelayed(it, PREVIEW_SCALE_DEBOUNCE_MS) }
        }

        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            title = ""
            setNavigationIcon(R.drawable.ic_arrow_back_24)
            navigationContentDescription = getString(R.string.back_to_library)
            setNavigationOnClickListener { handleBackNavigation() }
        }
        titleInput = findViewById<ImeBackTextInputEditText>(R.id.note_title).apply {
            onImeBack = ::handleBackNavigation
            setText(noteName)
            setSelection(text?.length ?: 0)
            val titleView = this
            val titleGestureDetector = GestureDetector(
                this@EditorActivity,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(event: MotionEvent): Boolean = true

                    override fun onDoubleTap(event: MotionEvent): Boolean {
                        enterTitleEditMode(titleView.getOffsetForPosition(event.x, event.y))
                        return true
                    }

                    override fun onLongPress(event: MotionEvent) {
                        enterTitleEditMode(titleView.getOffsetForPosition(event.x, event.y))
                    }
                }
            )
            setOnTouchListener { view, event ->
                if (mode != EditorMode.Read) return@setOnTouchListener false
                val handled = titleGestureDetector.onTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                handled
            }
            setOnFocusChangeListener { _, hasFocus ->
                isCursorVisible = hasFocus && mode == EditorMode.Edit
                if (!hasFocus && ::workspace.isInitialized) commitTitleRename()
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    clearFocus()
                    enterEditModeAt(lastActiveLine)
                    true
                } else false
            }
        }
        recyclerView = findViewById<RecyclerView>(R.id.note_content).apply {
            layoutManager = NoteLayoutManager(this@EditorActivity)
            adapter = noteAdapter
            itemAnimator = null
            // Focus is restored explicitly with a generation check, not by stale adapter positions.
            preserveFocusAfterLayout = false
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(view: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) onUserNavigation()
                }
            })
        }
        findViewById<NoteCanvasZoomLayout>(R.id.note_canvas).apply {
            onUserNavigation = ::onUserNavigation
            onScrollContent = { pixels -> recyclerView.scrollBy(0, pixels) }
        }
        noteAdapter.onPreviewLayoutChange = { userInitiated, change ->
            if (userInitiated) onUserNavigation()
            val anchor = currentViewportAnchor()
            val generation = viewportGeneration
            val revision = renderRevision.get()
            change()
            if (anchor != null && !isDestroyed) {
                val (position, offset) = noteAdapter.resolveViewportAnchor(anchor)
                (recyclerView.layoutManager as NoteLayoutManager).keepViewport(position, offset) { generation == viewportGeneration && revision == renderRevision.get() }
            }
        }
        modeButton = findViewById<AppCompatImageButton>(R.id.toggle_mode).also {
            it.setOnClickListener { toggleMode() }
        }
        pluginButton = findViewById<AppCompatImageButton>(R.id.plugins).also {
            it.setOnClickListener { showPluginPicker() }
        }
        undoButton = findViewById<AppCompatImageButton>(R.id.undo).also {
            it.setOnClickListener { undo() }
        }
        redoButton = findViewById<AppCompatImageButton>(R.id.redo).also {
            it.setOnClickListener { redo() }
        }
        findViewById<AppCompatImageButton>(R.id.insert_asset).setOnClickListener(::showInsertMenu)
        setupMarkdownToolbar()
        updateModeButton()
        updateTitleInteraction()
        updateMarkdownToolbar()
        updateHistoryButtons()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = handleBackNavigation()
        })
        refreshRows()
        pluginHost = MotePluginHost(this, ::onPluginsChanged)
        pluginHost.start()
        if (savedInstanceState == null) receiveSharedContent()
    }

    /** Appends text and files passed from [ShareReceiverActivity] to the end of the note. */
    private fun receiveSharedContent() {
        val text = intent.getStringExtra(EXTRA_SHARED_TEXT)
        val uris = IntentCompat.getParcelableArrayListExtra(intent, EXTRA_IMPORT_URIS, Uri::class.java)
            .orEmpty().filterNotNull()
        if (text != null) {
            updateHistoryFocus()
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            val last = if (document.markdown().isBlank()) {
                document = MarkdownDocument.parse(normalized)
                document.size - 1
            } else {
                var line = document.insertAfter(null, "")
                normalized.split('\n').forEach { source -> line = document.insertAfter(null, source) }
                line
            }
            recordHistory(MarkdownHistoryKind.Structural, last, 0)
            refreshRows()
            scheduleSave()
        }
        importAssets(uris, atEnd = true)
    }

    private fun onPluginsChanged(plugins: List<DiscoveredPlugin>) {
        val removed = availablePlugins.map(DiscoveredPlugin::pluginId).toSet() -
            plugins.map(DiscoveredPlugin::pluginId).toSet()
        removed.forEach(pluginResultGate::disconnectPlugin)
        if (activePluginId in removed) {
            activePluginRequestId?.let(pluginHost::cancel)
            dismissPluginProgress()
            Toast.makeText(this, R.string.plugin_unavailable, Toast.LENGTH_SHORT).show()
        }
        availablePlugins = plugins
        pluginButton.visibility = if (plugins.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Text selected in the line being edited, captured before plugin dialogs take focus. */
    private data class PendingPluginSelection(val range: PluginSelectionRange, val markdown: String)

    private fun currentPluginSelection(): PendingPluginSelection? {
        if (mode != EditorMode.Edit) return null
        val line = activeLine ?: return null
        val state = noteAdapter.activeEditState(line) ?: return null
        val lines = List(document.size) { document[it] }
        val range = PluginSelection.inDocument(
            lines,
            line,
            state.source,
            state.selectionStart,
            state.selectionEnd
        ) ?: return null
        return PendingPluginSelection(range, document.markdown())
    }

    private fun showPluginPicker() {
        if (availablePlugins.isEmpty()) return
        val selection = currentPluginSelection()
        if (availablePlugins.size == 1) {
            loadPluginActions(availablePlugins.single(), selection)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.plugins)
            .setItems(availablePlugins.map(DiscoveredPlugin::label).toTypedArray()) { _, index ->
                loadPluginActions(availablePlugins[index], selection)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadPluginActions(plugin: DiscoveredPlugin, selection: PendingPluginSelection?) {
        pluginHost.loadDescriptor(
            plugin,
            onLoaded = { descriptor -> showPluginActions(plugin, descriptor, selection) },
            onError = { message -> showPluginError(message) }
        )
    }

    private fun showPluginActions(
        plugin: DiscoveredPlugin,
        descriptor: PluginDescriptor,
        selection: PendingPluginSelection?
    ) {
        // Selection-only actions are listed first while text is selected, and hidden otherwise.
        val actions = descriptor.actions
            .filter { selection != null || it.selectionMode != PluginSelectionMode.REQUIRED }
            .sortedBy { if (selection != null && it.selectionMode != PluginSelectionMode.NONE) 0 else 1 }
        val labels = actions.map { action ->
            if (selection != null && action.selectionMode != PluginSelectionMode.NONE) {
                getString(R.string.plugin_action_on_selection, action.label)
            } else action.label
        }.toMutableList()
        val hasSettings = !descriptor.settingsActivity.isNullOrBlank()
        if (hasSettings) labels += getString(R.string.plugin_settings)
        val title = if (selection == null) descriptor.label else getString(
            R.string.plugin_title_with_selection,
            descriptor.label,
            selection.range.end - selection.range.start
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, index ->
                if (hasSettings && index == actions.size) {
                    openPluginSettings(plugin, descriptor)
                } else {
                    authorizePluginAction(plugin, descriptor, actions[index], selection)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun authorizePluginAction(
        plugin: DiscoveredPlugin,
        descriptor: PluginDescriptor,
        action: PluginAction,
        selection: PendingPluginSelection?
    ) {
        val approvals = PluginApprovalStore(this)
        if (approvals.isApproved(plugin.packageName, descriptor)) {
            executePluginAction(plugin, descriptor, action, selection)
            return
        }
        val permissionText = descriptor.capabilities
            .sortedBy(Enum<*>::name)
            .joinToString("\n") { "• ${pluginCapabilityLabel(it)}" }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.plugin_permissions)
            .setMessage("${descriptor.label}\n\n$permissionText")
            .setPositiveButton(R.string.plugin_allow) { _, _ ->
                approvals.approve(plugin.packageName, descriptor)
                executePluginAction(plugin, descriptor, action, selection)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun executePluginAction(
        plugin: DiscoveredPlugin,
        descriptor: PluginDescriptor,
        action: PluginAction,
        selection: PendingPluginSelection?
    ) {
        val markdown = document.markdown()
        val range = selection
            ?.takeIf { action.selectionMode != PluginSelectionMode.NONE }
            ?.let { pending ->
                // The offsets only make sense for the exact text they were measured on.
                if (pending.markdown != markdown) {
                    Toast.makeText(this, R.string.plugin_selection_changed, Toast.LENGTH_LONG).show()
                    return
                }
                pending.range
            }
        if (action.selectionMode == PluginSelectionMode.REQUIRED && range == null) return
        val requestId = UUID.randomUUID().toString()
        val revision = PluginDocumentGuard.revision(markdown)
        val request = PluginRequest(
            sessionId = pluginSessionId,
            requestId = requestId,
            actionId = action.id,
            baseRevision = revision,
            noteTitle = noteName,
            markdown = markdown,
            selectionStart = range?.start ?: -1,
            selectionEnd = range?.end ?: -1
        )
        pluginResultGate.start(requestId, descriptor.pluginId, revision)
        activePluginRequestId = requestId
        activePluginId = descriptor.pluginId
        showPluginProgress(requestId)
        pluginHost.execute(
            plugin,
            request,
            onResult = { result -> handlePluginResult(plugin, descriptor, result) },
            onError = { error -> handlePluginError(plugin, descriptor, error) }
        )
    }

    private fun showPluginProgress(requestId: String) {
        dismissPluginProgress()
        pluginProgressDialog = MaterialAlertDialogBuilder(this)
            .setMessage(R.string.plugin_processing)
            .setNegativeButton(R.string.plugin_cancel) { _, _ ->
                pluginHost.cancel(requestId)
                pluginResultGate.cancel(requestId)
                activePluginRequestId = null
                activePluginId = null
            }
            .setOnCancelListener {
                pluginHost.cancel(requestId)
                pluginResultGate.cancel(requestId)
                activePluginRequestId = null
                activePluginId = null
            }
            .show()
    }

    private fun handlePluginResult(
        plugin: DiscoveredPlugin,
        descriptor: PluginDescriptor,
        result: PluginResult
    ) {
        dismissPluginProgress()
        activePluginRequestId = null
        activePluginId = null
        val current = document.markdown()
        if (!pluginResultGate.accept(result, PluginDocumentGuard.revision(current))) {
            Toast.makeText(this, R.string.plugin_stale_result, Toast.LENGTH_LONG).show()
            return
        }
        when (val validation = PluginDocumentGuard.validate(current, result.markdown)) {
            is PluginDocumentGuard.ValidationResult.Invalid -> {
                showPluginError(validation.reason)
            }
            PluginDocumentGuard.ValidationResult.Valid -> {
                if (current == result.markdown) {
                    Toast.makeText(this, R.string.plugin_no_changes, Toast.LENGTH_SHORT).show()
                } else {
                    showPluginPreview(plugin, descriptor, current, result)
                }
            }
        }
    }

    private fun showPluginPreview(
        plugin: DiscoveredPlugin,
        descriptor: PluginDescriptor,
        original: String,
        result: PluginResult
    ) {
        val diff = LineDiff.diff(original, result.markdown)
        val content = TextView(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setTextColor(com.mlevngr.inknote.appearance.ThemeColors.resolve(
                this@EditorActivity,
                R.attr.inkNoteTextPrimary
            ))
            textSize = 14f
            setTextIsSelectable(true)
            text = pluginDiffText(result.summary, diff)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.plugin_preview)
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton(R.string.plugin_apply) { _, _ ->
                if (document.markdown() != original) {
                    Toast.makeText(this, R.string.plugin_stale_result, Toast.LENGTH_LONG).show()
                } else {
                    applyPluginResult(result.markdown)
                }
            }
            .apply {
                if (descriptor.settingsActivity != null) {
                    setNeutralButton(R.string.plugin_settings) { _, _ ->
                        openPluginSettings(plugin, descriptor)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Changed lines with two lines of context; unchanged stretches are folded. */
    private fun pluginDiffText(summary: String, diff: List<LineDiff.Line>): CharSequence {
        val secondary = com.mlevngr.inknote.appearance.ThemeColors.resolve(this, R.attr.inkNoteTextSecondary)
        val builder = SpannableStringBuilder()
        if (summary.isNotBlank()) builder.append(summary).append("\n")
        val added = diff.count { it.kind == LineDiff.Kind.Added }
        val removed = diff.count { it.kind == LineDiff.Kind.Removed }
        builder.inSpans(ForegroundColorSpan(secondary)) {
            append(getString(R.string.plugin_diff_stats, added, removed)).append("\n\n")
        }
        for (item in LineDiff.preview(diff)) {
            if (builder.length > MAX_PREVIEW_CHARS) {
                builder.append("…")
                break
            }
            when (item) {
                is LineDiff.PreviewItem.Folded -> builder.inSpans(
                    ForegroundColorSpan(secondary),
                    StyleSpan(Typeface.ITALIC)
                ) { append(getString(R.string.plugin_diff_folded, item.count)).append("\n") }
                is LineDiff.PreviewItem.Change -> {
                    val line = item.line
                    val text = line.text.ifEmpty { " " }
                    when (line.kind) {
                        LineDiff.Kind.Same -> builder.inSpans(ForegroundColorSpan(secondary)) {
                            append("   ").append(text)
                        }
                        LineDiff.Kind.Removed -> builder.inSpans(
                            BackgroundColorSpan(DIFF_REMOVED_BACKGROUND),
                            StrikethroughSpan()
                        ) { append(" − ").append(text) }
                        LineDiff.Kind.Added -> builder.inSpans(BackgroundColorSpan(DIFF_ADDED_BACKGROUND)) {
                            append(" + ").append(text)
                        }
                    }
                    builder.append("\n")
                }
            }
        }
        return builder
    }

    private fun applyPluginResult(markdown: String) {
        updateHistoryFocus()
        document = MarkdownDocument.parse(markdown)
        lastActiveLine = 0
        recordHistory(MarkdownHistoryKind.Structural, null, 0)
        if (mode == EditorMode.Edit) {
            enterReadMode()
        } else {
            refreshRows()
            scheduleSave()
        }
    }

    private fun handlePluginError(
        plugin: DiscoveredPlugin,
        descriptor: PluginDescriptor,
        error: PluginError
    ) {
        dismissPluginProgress()
        pluginResultGate.cancel(error.requestId)
        activePluginRequestId = null
        activePluginId = null
        showPluginError(error.message, plugin, descriptor)
    }

    private fun showPluginError(
        message: String,
        plugin: DiscoveredPlugin? = null,
        descriptor: PluginDescriptor? = null
    ) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.plugins)
            .setMessage(message)
            .apply {
                if (plugin != null && descriptor?.settingsActivity != null) {
                    setPositiveButton(R.string.plugin_settings) { _, _ ->
                        openPluginSettings(plugin, descriptor)
                    }
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun openPluginSettings(plugin: DiscoveredPlugin, descriptor: PluginDescriptor) {
        val activityName = descriptor.settingsActivity ?: return
        runCatching {
            startActivity(Intent().setComponent(ComponentName(plugin.packageName, activityName)))
        }.onFailure { showPluginError(getString(R.string.plugin_unavailable)) }
    }

    private fun dismissPluginProgress() {
        pluginProgressDialog?.dismiss()
        pluginProgressDialog = null
    }

    private fun pluginCapabilityLabel(capability: PluginCapability): String =
        PluginCapabilityLabels.label(capability)

    private fun toggleMode() {
        if (mode == EditorMode.Read) enterEditMode() else enterReadMode()
    }

    private fun handleBackNavigation() {
        if (mode == EditorMode.Edit) enterReadMode() else finish()
    }

    private fun enterEditMode() {
        // A toolbar mode switch edits the area being read, not a stale line near the note's start.
        enterEditModeAt(currentViewportAnchor()?.line ?: lastActiveLine)
    }

    private fun enterEditModeAt(lineIndex: Int) {
        mode = EditorMode.Edit
        activeLine = lineIndex.coerceIn(0, document.size - 1)
        lastActiveLine = activeLine ?: 0
        updateHistoryFocus()
        updateModeButton()
        updateTitleInteraction()
        updateMarkdownToolbar()
        updateHistoryButtons()
        refreshRows(requestFocus = true)
    }

    private fun enterTitleEditMode(cursorPosition: Int? = null) {
        onUserNavigation()
        mode = EditorMode.Edit
        activeLine = null
        history.breakGroup()
        updateModeButton()
        updateTitleInteraction()
        updateMarkdownToolbar()
        updateHistoryButtons()
        refreshRows()
        val generation = viewportGeneration
        titleInput.post {
            if (isDestroyed || generation != viewportGeneration ||
                mode != EditorMode.Edit || activeLine != null
            ) return@post
            titleInput.requestFocus()
            val titleLength = titleInput.text?.length ?: 0
            titleInput.setSelection((cursorPosition ?: titleLength).coerceIn(0, titleLength))
            getSystemService<InputMethodManager>()
                ?.showSoftInput(titleInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun enterReadMode() {
        onUserNavigation()
        mode = EditorMode.Read
        activeLine?.let { lastActiveLine = it }
        activeLine = null
        history.breakGroup()
        titleInput.clearFocus()
        getSystemService<InputMethodManager>()?.hideSoftInputFromWindow(recyclerView.windowToken, 0)
        recyclerView.clearFocus()
        updateModeButton()
        updateTitleInteraction()
        updateMarkdownToolbar()
        updateHistoryButtons()
        refreshRows()
        scheduleSave()
    }

    private fun updateModeButton() {
        val reading = mode == EditorMode.Read
        modeButton.setImageResource(if (reading) R.drawable.ic_edit_24 else R.drawable.ic_read_mode_24)
        modeButton.contentDescription = getString(
            if (reading) R.string.switch_to_edit_mode else R.string.switch_to_read_mode
        )
    }

    private fun updateTitleInteraction() {
        val editing = mode == EditorMode.Edit
        titleInput.isFocusable = editing
        titleInput.isFocusableInTouchMode = editing
        titleInput.isCursorVisible = editing && titleInput.hasFocus()
    }

    private fun setupMarkdownToolbar() {
        markdownToolbar = findViewById(R.id.markdown_toolbar)
        headingButton = findViewById<MaterialButton>(R.id.markdown_heading).also { button ->
            button.setOnClickListener { showHeadingMenu() }
        }
        findViewById<View>(R.id.markdown_bold).setOnClickListener {
            applyMarkdownEdit(MarkdownEditEngine::bold)
        }
        findViewById<View>(R.id.markdown_italic).setOnClickListener {
            applyMarkdownEdit(MarkdownEditEngine::italic)
        }
        findViewById<View>(R.id.markdown_strikethrough).setOnClickListener {
            applyMarkdownEdit(MarkdownEditEngine::strikethrough)
        }
        findViewById<View>(R.id.markdown_task).setOnClickListener {
            applyBlockStyle(MarkdownBlockStyle.Task)
        }
        findViewById<View>(R.id.markdown_bullet_list).setOnClickListener {
            applyBlockStyle(MarkdownBlockStyle.Bullet)
        }
        findViewById<View>(R.id.markdown_numbered_list).setOnClickListener {
            toggleOrderedList()
        }
        findViewById<View>(R.id.markdown_quote).setOnClickListener {
            applyBlockStyle(MarkdownBlockStyle.Quote)
        }
        findViewById<View>(R.id.markdown_inline_code).setOnClickListener {
            applyMarkdownEdit(MarkdownEditEngine::inlineCode)
        }
        findViewById<View>(R.id.markdown_link).setOnClickListener {
            val placeholder = getString(R.string.markdown_link_placeholder)
            applyMarkdownEdit { source, start, end ->
                MarkdownEditEngine.link(source, start, end, placeholder)
            }
        }
    }

    private fun showHeadingMenu() {
        val current = activeLine?.let { MarkdownEditEngine.headingLevel(document[it]) } ?: 0
        PopupMenu(this, headingButton).apply {
            menu.add(Menu.NONE, 0, 0, getString(R.string.markdown_body))
            val labels = intArrayOf(
                R.string.markdown_heading_1,
                R.string.markdown_heading_2,
                R.string.markdown_heading_3,
                R.string.markdown_heading_4,
                R.string.markdown_heading_5,
                R.string.markdown_heading_6
            )
            labels.forEachIndexed { index, label ->
                val level = index + 1
                menu.add(Menu.NONE, level, level, "H$level  ${getString(label)}")
            }
            menu.setGroupCheckable(Menu.NONE, true, true)
            menu.findItem(current)?.isChecked = true
            setOnMenuItemClickListener { item ->
                applyMarkdownEdit { source, start, end ->
                    MarkdownEditEngine.setHeading(source, start, end, item.itemId)
                }
                true
            }
            show()
        }
    }

    private fun applyBlockStyle(style: MarkdownBlockStyle) {
        applyMarkdownEdit { source, start, end ->
            MarkdownEditEngine.toggleBlock(source, start, end, style)
        }
    }

    private fun toggleOrderedList() {
        val line = activeLine ?: return
        val current = noteAdapter.activeEditState(line) ?: MarkdownEditResult(
            source = document[line],
            selectionStart = document[line].length,
            selectionEnd = document[line].length
        )
        updateHistoryFocus(current)
        val toggled = MarkdownEditEngine.toggleBlock(
            current.source,
            current.selectionStart,
            current.selectionEnd,
            MarkdownBlockStyle.Ordered
        )
        document.update(line, toggled.source)

        val selection = if (MarkdownEditEngine.isOrderedLine(toggled.source)) {
            document.renumberOrderedListAt(line)
            MarkdownEditEngine.adjustSelectionAfterOrderedRenumber(
                toggled.source,
                document[line],
                toggled.selectionStart,
                toggled.selectionEnd
            )
        } else {
            val removedNumber = MarkdownEditEngine.orderedNumber(current.source)
            val removedIndent = MarkdownEditEngine.orderedIndent(current.source)
            document.renumberOrderedListAt(line - 1)
            val nextIndent = document.getOrNull(line + 1)?.let(MarkdownEditEngine::orderedIndent)
            if (nextIndent == removedIndent) {
                document.renumberOrderedListAt(line + 1, startingNumber = removedNumber)
            }
            toggled
        }
        recordHistory(
            MarkdownHistoryKind.Structural,
            line,
            selection.selectionEnd,
            selection.selectionStart
        )
        refreshRows(
            requestFocus = true,
            cursorPosition = selection.selectionEnd,
            selectionStart = selection.selectionStart
        )
        scheduleSave()
    }

    private fun applyMarkdownEdit(
        transform: (String, Int, Int) -> MarkdownEditResult
    ) {
        val line = activeLine ?: return
        updateHistoryFocus()
        noteAdapter.editActiveLine(line, transform)
    }

    private fun updateMarkdownToolbar() {
        val line = activeLine
        val visible = mode == EditorMode.Edit && line != null
        markdownToolbar.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            val level = MarkdownEditEngine.headingLevel(document[line])
            headingButton.text = if (level == 0) getString(R.string.markdown_body) else "H$level"
        }
    }

    private fun recordHistory(
        kind: MarkdownHistoryKind,
        line: Int?,
        cursor: Int,
        selectionStart: Int = cursor
    ) {
        history.record(
            state = MarkdownHistoryState(
                markdown = document.markdown(),
                activeLine = line,
                selectionStart = selectionStart,
                selectionEnd = cursor
            ),
            kind = kind,
            line = line,
            timestampMillis = SystemClock.uptimeMillis()
        )
        updateHistoryButtons()
    }

    private fun updateHistoryFocus(editorState: MarkdownEditResult? = null) {
        val line = activeLine ?: return
        val editor = editorState ?: noteAdapter.activeEditState(line)
        val cursor = editor?.selectionEnd ?: document[line].length
        history.updateCurrentState(
            MarkdownHistoryState(
                markdown = document.markdown(),
                activeLine = line,
                selectionStart = editor?.selectionStart ?: cursor,
                selectionEnd = cursor
            )
        )
        history.breakGroup()
    }

    private fun undo() {
        history.undo()?.let(::restoreHistoryState)
    }

    private fun redo() {
        history.redo()?.let(::restoreHistoryState)
    }

    private fun restoreHistoryState(state: MarkdownHistoryState) {
        clearAssetTransfer()
        document = MarkdownDocument.parse(state.markdown)
        val line = (state.activeLine ?: lastActiveLine).coerceIn(0, document.size - 1)
        lastActiveLine = line
        activeLine = line.takeIf { mode == EditorMode.Edit }
        updateMarkdownToolbar()
        updateHistoryButtons()
        refreshRows(
            requestFocus = mode == EditorMode.Edit,
            cursorPosition = state.selectionEnd,
            selectionStart = state.selectionStart
        )
        scheduleSave()
    }

    private fun updateHistoryButtons() {
        if (!::undoButton.isInitialized || !::redoButton.isInitialized) return
        undoButton.visibility = View.VISIBLE
        redoButton.visibility = View.VISIBLE
        undoButton.isEnabled = history.canUndo
        redoButton.isEnabled = history.canRedo
        undoButton.alpha = if (history.canUndo) 1f else DISABLED_ALPHA
        redoButton.alpha = if (history.canRedo) 1f else DISABLED_ALPHA
    }

    private fun commitTitleRename(): Boolean {
        val requested = titleInput.text?.toString().orEmpty()
        if (requested == noteName) return true

        saveTask?.let(main::removeCallbacks)
        saveTask = null
        return runCatching {
            synchronized(workspaceLock) {
                val markdown = document.markdown()
                workspace.save(markdown)
                persistedMarkdown = markdown
                val renamed = library.renameNote(folderLocation, noteName, requested)
                noteName = renamed.name
                workspace = NoteWorkspace(this, folderLocation, noteName)
                rowFactory = HybridRowFactory(PreviewRowFactory(workspace))
            }
            if (titleInput.text?.toString() != noteName) {
                titleInput.setText(noteName)
                titleInput.setSelection(titleInput.text?.length ?: 0)
            }
            refreshRows()
            true
        }.getOrElse { error ->
            titleInput.setText(noteName)
            titleInput.setSelection(titleInput.text?.length ?: 0)
            Toast.makeText(
                this,
                error.message ?: getString(R.string.rename_failed),
                Toast.LENGTH_LONG
            ).show()
            false
        }
    }

    private fun activateLine(index: Int) {
        if (mode != EditorMode.Edit || activeLine == index) return
        activeLine = index
        lastActiveLine = index
        updateHistoryFocus()
        updateMarkdownToolbar()
        refreshRows(requestFocus = true)
    }

    private fun toggleTask(index: Int) {
        if (index !in 0 until document.size) return
        val editorState = activeLine?.let(noteAdapter::activeEditState)
        updateHistoryFocus(editorState)
        if (!document.toggleTask(index)) return

        val historyLine = activeLine
        val cursor = editorState?.selectionEnd ?: 0
        val selectionStart = editorState?.selectionStart ?: cursor
        recordHistory(MarkdownHistoryKind.Structural, historyLine, cursor, selectionStart)
        // Checking a task is not a request to navigate back to the old editor.
        refreshRows()
        scheduleSave()
    }

    private fun updateLine(
        index: Int,
        source: String,
        kind: MarkdownHistoryKind,
        selectionStart: Int,
        selectionEnd: Int
    ) {
        if (index !in 0 until document.size) return
        followActiveEditor = true
        val update = document.updateWithOrderedListReconciliation(
            index,
            source,
            selectionStart,
            selectionEnd
        )
        recordHistory(kind, index, update.edit.selectionEnd, update.edit.selectionStart)
        updateMarkdownToolbar()
        if (update.renumbered) {
            refreshRows(
                requestFocus = true,
                cursorPosition = update.edit.selectionEnd,
                selectionStart = update.edit.selectionStart
            )
        }
        scheduleSave()
        if (kind == MarkdownHistoryKind.Delete && deleteRefreshTask != null) {
            scheduleDeleteRefresh(update.edit.selectionEnd)
        }
        ensureActiveEditorVisible()
    }

    private fun splitLine(index: Int, cursor: Int) {
        if (mode != EditorMode.Edit || index !in 0 until document.size) return
        updateHistoryFocus(
            MarkdownEditResult(document[index], cursor, cursor)
        )
        val taskSplit = MarkdownEditEngine.splitTaskLine(document[index], cursor)
        val orderedSplit = if (taskSplit == null) {
            MarkdownEditEngine.splitOrderedLine(document[index], cursor)
        } else null
        val cursorPosition = if (taskSplit != null) {
            if (taskSplit.nextLine == null) {
                val oldNumber = MarkdownEditEngine.orderedNumber(document[index])
                val oldIndent = MarkdownEditEngine.orderedIndent(document[index])
                document.update(index, taskSplit.currentLine)
                if (oldNumber != null &&
                    document.getOrNull(index + 1)?.let(MarkdownEditEngine::orderedIndent) == oldIndent
                ) {
                    document.renumberOrderedListAt(index + 1, startingNumber = oldNumber)
                }
                activeLine = index
            } else {
                document.replaceLine(index, listOf(taskSplit.currentLine, taskSplit.nextLine))
                activeLine = index + 1
                document.renumberOrderedListAt(index + 1)
            }
            taskSplit.nextCursor
        } else if (orderedSplit == null) {
            activeLine = document.splitLine(index, cursor)
            0
        } else {
            document.replaceLine(index, listOf(orderedSplit.currentLine, orderedSplit.nextLine))
            activeLine = index + 1
            document.renumberOrderedListAt(index + 1)
            MarkdownEditEngine.orderedPrefixLength(document[index + 1]) ?: 0
        }
        lastActiveLine = activeLine ?: index
        recordHistory(MarkdownHistoryKind.Structural, activeLine, cursorPosition)
        updateMarkdownToolbar()
        refreshRows(requestFocus = true, cursorPosition = cursorPosition)
        scheduleSave()
    }

    private fun mergeWithPrevious(index: Int, beforeLength: Int, byCodePoints: Boolean): Boolean {
        if (mode != EditorMode.Edit || index !in 0 until document.size) return false
        updateHistoryFocus(
            MarkdownEditResult(document[index], 0, 0)
        )
        document.removeEmptyPdfPageNoteAt(index)?.let { removal ->
            activeLine = removal.focusLine
            lastActiveLine = removal.focusLine
                ?: removal.startLine.coerceAtMost(document.size - 1)
            if (removal.focusLine == null) mode = EditorMode.Read
            recordHistory(
                MarkdownHistoryKind.Structural,
                removal.focusLine,
                removal.focusCursor
            )
            updateModeButton()
            updateTitleInteraction()
            updateMarkdownToolbar()
            updateHistoryButtons()
            refreshRows(
                requestFocus = removal.focusLine != null,
                cursorPosition = removal.focusCursor
            )
            scheduleSave()
            return true
        }
        if (document.getOrNull(index - 1)?.let(PdfPageNotes::isMarker) == true) return false
        val deletedLine = document.getOrNull(index)
        val deletedNumber = deletedLine?.let(MarkdownEditEngine::orderedNumber)
        val deletedIndent = deletedLine?.let(MarkdownEditEngine::orderedIndent)
        val result = document.deleteBackwardAtLineStart(index, beforeLength, byCodePoints)
            ?: return false
        if (beforeLength == 1 && deletedNumber != null &&
            document.getOrNull(index)?.let(MarkdownEditEngine::orderedIndent) == deletedIndent
        ) {
            document.renumberOrderedListAt(index, startingNumber = deletedNumber)
        }
        activeLine = result.lineIndex
        lastActiveLine = activeLine ?: 0
        recordHistory(MarkdownHistoryKind.Structural, activeLine, result.cursor)
        renderRevision.incrementAndGet()
        val patched = noteAdapter.applyDeletion(
            oldEditorLine = index,
            newEditorLine = result.lineIndex,
            removedLineStart = result.lineIndex,
            removedLineCount = index - result.lineIndex,
            newSource = document[result.lineIndex],
            cursor = result.cursor
        )
        cleanupRemovedImages(result.removedImages)
        updateMarkdownToolbar()
        if (patched) {
            displayedLines = document.snapshot()
            scheduleDeleteRefresh(result.cursor)
        } else refreshRows(requestFocus = true, cursorPosition = result.cursor)
        scheduleSave()
        return true
    }

    private fun deleteImageFromEditor(index: Int): Boolean {
        if (mode != EditorMode.Edit || index !in 0 until document.size) return false
        updateHistoryFocus()
        val oldSize = document.size
        val result = document.deleteImageLine(index) ?: return false
        activeLine = result.lineIndex
        lastActiveLine = result.lineIndex
        recordHistory(MarkdownHistoryKind.Structural, result.lineIndex, result.cursor)
        renderRevision.incrementAndGet()
        val patched = noteAdapter.applyDeletion(
            oldEditorLine = index,
            newEditorLine = result.lineIndex,
            removedLineStart = if (index < oldSize - 1) index + 1 else (index - 1).coerceAtLeast(0),
            removedLineCount = if (oldSize > 1) 1 else 0,
            newSource = document[result.lineIndex],
            cursor = result.cursor
        )
        cleanupRemovedImages(result.removedImages)
        updateMarkdownToolbar()
        if (patched) {
            displayedLines = document.snapshot()
            scheduleDeleteRefresh(result.cursor)
        } else refreshRows(requestFocus = true, cursorPosition = result.cursor)
        scheduleSave()
        return true
    }

    private fun replaceLineFromEditor(index: Int, source: String, cursor: Int) {
        if (mode != EditorMode.Edit || index !in 0 until document.size) return
        val normalized = source.replace("\r\n", "\n").replace('\r', '\n')
        if ('\n' !in normalized) return
        val expanded = MarkdownEditEngine.expandTaskLineBreaks(normalized, cursor)
        document.replaceLine(index, expanded.lines)
        activeLine = index + expanded.relativeLine
        lastActiveLine = activeLine ?: index
        recordHistory(MarkdownHistoryKind.Structural, activeLine, expanded.cursor)
        updateMarkdownToolbar()
        refreshRows(requestFocus = true, cursorPosition = expanded.cursor)
        scheduleSave()
    }

    private fun appendLineAtEnd() {
        val lastLine = document.size - 1
        val inserted = !document[lastLine].isBlank()
        val target = if (document[lastLine].isBlank()) {
            lastLine
        } else {
            document.insertAfter(lastLine, "")
        }
        if (inserted) recordHistory(MarkdownHistoryKind.Structural, target, 0)
        enterEditModeAt(target)
        scheduleSave()
    }

    private fun currentViewportAnchor(): NoteViewportAnchor? {
        val visibleTop = findViewById<NoteCanvasZoomLayout>(R.id.note_canvas)
            .visibleTopIn(recyclerView).coerceAtLeast(recyclerView.paddingTop.toFloat())
        val child = (0 until recyclerView.childCount).asSequence()
            .map(recyclerView::getChildAt)
            .firstOrNull { it.bottom > visibleTop } ?: return null
        return noteAdapter.viewportAnchor(
            recyclerView.getChildAdapterPosition(child), child.top - recyclerView.paddingTop
        )
    }

    private fun onUserNavigation() {
        viewportGeneration++
        followActiveEditor = false
        noteAdapter.cancelPendingFocus()
        (recyclerView.layoutManager as NoteLayoutManager).cancelViewportRestore()
    }

    private fun refreshRows(
        requestFocus: Boolean = false,
        cursorPosition: Int? = null,
        selectionStart: Int? = null
    ) {
        deleteRefreshTask?.let(main::removeCallbacks)
        deleteRefreshTask = null
        noteAdapter.cancelPendingFocus()
        if (requestFocus) {
            viewportGeneration++
            followActiveEditor = true
        }
        val navigation = viewportGeneration
        val revision = renderRevision.incrementAndGet()
        val lines = document.snapshot()
        val active = activeLine
        val editing = mode == EditorMode.Edit
        io.execute {
            val rows = rowFactory.create(lines, active)
            main.post {
                if (!isDestroyed && revision == renderRevision.get()) {
                    val manager = recyclerView.layoutManager as NoteLayoutManager
                    // Capture immediately before applying: the user may have scrolled during rendering.
                    val anchor = currentViewportAnchor()
                    val mappedAnchor = anchor?.copy(
                        line = NoteViewportAnchor.mapLine(displayedLines, lines, anchor.line)
                    )
                    val navigate = requestFocus && navigation == viewportGeneration
                    val retainedState = active?.takeIf { editing && followActiveEditor }
                        ?.let(noteAdapter::focusedEditState)
                    noteAdapter.submit(
                        rows,
                        editing,
                        active.takeIf { navigate || retainedState != null },
                        if (navigate) cursorPosition else retainedState?.selectionEnd,
                        if (navigate) selectionStart else retainedState?.selectionStart,
                        showKeyboard = navigate
                    )
                    displayedLines = lines
                    if (!navigate && mappedAnchor != null) {
                        val restoreGeneration = viewportGeneration
                        val (position, offset) = noteAdapter.resolveViewportAnchor(mappedAnchor)
                        manager.keepViewport(position, offset) { restoreGeneration == viewportGeneration && revision == renderRevision.get() }
                    }
                    if (navigate) ensureActiveEditorVisible(allowLocate = true)
                }
            }
        }
    }

    private fun scheduleDeleteRefresh(fallbackCursor: Int) {
        deleteRefreshTask?.let(main::removeCallbacks)
        deleteRefreshTask = Runnable {
            deleteRefreshTask = null
            // Reconciliation is not a new edit/navigation intent. submit retains visible selection.
            refreshRows(cursorPosition = fallbackCursor)
        }.also { main.postDelayed(it, DELETE_REFRESH_DEBOUNCE_MS) }
    }

    private fun ensureActiveEditorVisible(allowLocate: Boolean = false) {
        if (!followActiveEditor || mode != EditorMode.Edit) return
        val line = activeLine ?: return
        val generation = viewportGeneration
        val revision = renderRevision.get()
        recyclerView.post {
            if (isDestroyed || generation != viewportGeneration || revision != renderRevision.get() ||
                activeLine != line || mode != EditorMode.Edit || !followActiveEditor
            ) return@post
            val position = noteAdapter.positionOfLine(line)
            if (position < 0) return@post
            val holder = recyclerView.findViewHolderForAdapterPosition(position)
            if (holder == null) {
                if (allowLocate) {
                    recyclerView.scrollToPosition(position)
                    ensureActiveEditorVisible()
                }
                return@post
            }
            val editor = holder.itemView as? android.widget.EditText ?: return@post
            if (!allowLocate && !editor.hasFocus()) return@post
            val layout = editor.layout ?: return@post
            val cursor = editor.selectionEnd.coerceIn(0, editor.length())
            val textLine = layout.getLineForOffset(cursor)
            val x = layout.getPrimaryHorizontal(cursor).toInt() + editor.totalPaddingLeft - editor.scrollX
            val top = layout.getLineTop(textLine) + editor.totalPaddingTop - editor.scrollY
            val bottom = layout.getLineBottom(textLine) + editor.totalPaddingTop - editor.scrollY
            findViewById<NoteCanvasZoomLayout>(R.id.note_canvas).revealDescendantRect(
                editor, Rect(x - dp(4), top - dp(4), x + dp(4), bottom + dp(8))
            )
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun scheduleSave() {
        saveTask?.let(main::removeCallbacks)
        val markdown = document.markdown()
        val generation = documentGeneration
        saveTask = Runnable {
            io.execute { persist(markdown, generation) }
        }.also {
            main.postDelayed(it, SAVE_DELAY_MS)
        }
    }

    /** Runs on [io]. Skips stale and unchanged saves so they cannot clobber external edits. */
    private fun persist(markdown: String, generation: Int) = synchronized(workspaceLock) {
        if (noteRemovedExternally || generation != documentGeneration) return@synchronized
        if (markdown == persistedMarkdown) return@synchronized
        workspace.save(markdown)
        persistedMarkdown = markdown
    }

    /**
     * Shared-folder sync runs whenever the editor stops, and may bring in edits made by another
     * app or device. Reload them on return instead of keeping a stale copy that the next save
     * would write back over the newer file.
     */
    private fun reloadIfChangedExternally() {
        val snapshot = document.markdown()
        val generation = documentGeneration
        io.execute {
            val disk = synchronized(workspaceLock) {
                if (generation != documentGeneration) return@execute
                val current = workspace.readCurrent()
                if (current == persistedMarkdown) return@execute
                current
            }
            main.post {
                if (isFinishing || isDestroyed) return@post
                // Edits typed while the check ran win; they are saved over the external change.
                if (generation != documentGeneration || document.markdown() != snapshot) return@post
                if (disk == null) {
                    synchronized(workspaceLock) {
                        noteRemovedExternally = true
                        documentGeneration++
                    }
                    saveTask?.let(main::removeCallbacks)
                    saveTask = null
                    Toast.makeText(this, R.string.note_removed_externally, Toast.LENGTH_LONG).show()
                    finish()
                    return@post
                }
                synchronized(workspaceLock) {
                    persistedMarkdown = disk
                    documentGeneration++
                }
                applyExternalMarkdown(disk)
            }
        }
    }

    private fun applyExternalMarkdown(markdown: String) {
        saveTask?.let(main::removeCallbacks)
        saveTask = null
        updateHistoryFocus()
        document = MarkdownDocument.parse(markdown)
        lastActiveLine = lastActiveLine.coerceIn(0, (document.size - 1).coerceAtLeast(0))
        // Structural step, so undo can bring back the version that was open before.
        recordHistory(MarkdownHistoryKind.Structural, null, 0)
        if (mode == EditorMode.Edit) enterReadMode() else refreshRows()
        updateHistoryButtons()
        Toast.makeText(this, R.string.note_reloaded_externally, Toast.LENGTH_SHORT).show()
    }

    private fun showInsertMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, INSERT_MEDIA, 0, R.string.insert_from_gallery)
            if (packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                menu.add(0, INSERT_CAMERA, 1, R.string.insert_from_camera)
            }
            menu.add(0, INSERT_FILES, 2, R.string.insert_from_files)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    INSERT_MEDIA -> pickMedia.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                    INSERT_CAMERA -> launchCamera()
                    INSERT_FILES -> pickFiles.launch(arrayOf("*/*"))
                }
                true
            }
        }.show()
    }

    private fun launchCamera() {
        val directory = File(cacheDir, CAMERA_DIRECTORY).apply { mkdirs() }
        // Captures left by an earlier crash are never imported; do not let them pile up.
        directory.listFiles().orEmpty().filter { it != pendingCapture }.forEach(File::delete)
        val capture = File(directory, "capture-${UUID.randomUUID()}.jpg")
        pendingCapture = capture
        runCatching { takePicture.launch(cameraUri(capture)) }.onFailure {
            pendingCapture = null
            capture.delete()
            Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun cameraUri(capture: File): Uri {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.getDefault()).format(Date())
        return FileProvider.getUriForFile(
            this,
            AssetIntents.authority(this),
            capture,
            getString(R.string.camera_photo_name, stamp)
        )
    }

    /**
     * Copies every file into the note, then inserts them in the picked order as one undo step.
     * Files that fail are reported together instead of aborting the rest.
     */
    private fun importAssets(
        uris: List<Uri>,
        atEnd: Boolean = false,
        onFinished: (() -> Unit)? = null
    ) {
        if (uris.isEmpty()) {
            onFinished?.invoke()
            return
        }
        if (uris.size > 1) {
            Toast.makeText(this, getString(R.string.importing_files, uris.size), Toast.LENGTH_SHORT)
                .show()
        }
        io.execute {
            val results = uris.map { uri ->
                runCatching { synchronized(workspaceLock) { workspace.import(contentResolver, uri) } }
            }
            onFinished?.invoke()
            main.post {
                if (isFinishing || isDestroyed) return@post
                // A blank new note starts with one empty line; put shared files above it.
                var line = when {
                    !atEnd -> activeLine
                    document.markdown().isBlank() -> -1
                    else -> null
                }
                var lastInserted: Int? = null
                results.forEach { result ->
                    result.onSuccess { asset ->
                        line = document.insertAfter(line, asset.markdown())
                        lastInserted = line
                    }
                }
                lastInserted?.let { inserted ->
                    recordHistory(MarkdownHistoryKind.Structural, inserted, 0)
                    refreshRows()
                    scheduleSave()
                }
                val failures = results.mapNotNull { it.exceptionOrNull() }
                if (failures.isNotEmpty()) {
                    val reason = failures.first().message ?: getString(R.string.unknown_error)
                    val message = if (failures.size == 1) getString(R.string.import_failed, reason)
                    else getString(R.string.import_some_failed, failures.size, uris.size, reason)
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun addPdfPageNote(lineIndex: Int, pageIndex: Int) {
        if (lineIndex !in 0 until document.size) return
        updateHistoryFocus()
        val noteLine = runCatching {
            document.insertPdfPageNote(lineIndex, pageIndex) { UUID.randomUUID().toString() }
        }.getOrElse {
            Toast.makeText(this, getString(R.string.add_pdf_page_note_failed), Toast.LENGTH_LONG)
                .show()
            return
        }
        mode = EditorMode.Edit
        activeLine = noteLine
        lastActiveLine = noteLine
        recordHistory(MarkdownHistoryKind.Structural, noteLine, 0)
        updateModeButton()
        updateTitleInteraction()
        updateMarkdownToolbar()
        updateHistoryButtons()
        refreshRows(requestFocus = true, cursorPosition = 0)
        scheduleSave()
    }

    private fun showAssetActions(lineIndex: Int, file: File, label: String) {
        val actions = arrayOf(
            getString(R.string.open_inserted_file),
            getString(R.string.share_inserted_file),
            getString(R.string.cut_inserted_file),
            getString(R.string.copy_inserted_file),
            getString(R.string.remove_inserted_file)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(label.ifBlank { file.name })
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> openAsset(file, label)
                    1 -> runCatching { AssetIntents.share(this, file, label.ifBlank { file.name }) }
                        .onFailure { showAssetIntentFailure() }
                    2 -> stageAssetTransfer(lineIndex, file, label, cut = true)
                    3 -> stageAssetTransfer(lineIndex, file, label, cut = false)
                    4 -> confirmDeleteAsset(lineIndex, file)
                }
            }
            .show()
    }

    private fun openAsset(file: File, label: String) {
        val opened = runCatching { AssetIntents.open(this, file, label.ifBlank { file.name }) }
            .getOrDefault(false)
        if (!opened) showAssetIntentFailure()
    }

    private fun showAssetIntentFailure() {
        Toast.makeText(this, R.string.open_inserted_file_unavailable, Toast.LENGTH_LONG).show()
    }

    private fun stageAssetTransfer(lineIndex: Int, file: File, label: String, cut: Boolean) {
        if (lineIndex !in 0 until document.size) return
        updateHistoryFocus()
        val originalSource = document.assetBlockSource(lineIndex)
        val source = if (cut) originalSource else {
            val firstLine = originalSource.lineSequence().firstOrNull().orEmpty()
            val instanceId = MarkdownAssetParser.parseAssetEmbed(firstLine)?.instanceId
            if (instanceId == null) originalSource
            else PdfPageNotes.rekey(originalSource, UUID.randomUUID().toString())
        }
        val assetPath = runCatching {
            file.canonicalFile.relativeTo(workspace.root.canonicalFile).invariantSeparatorsPath
        }.getOrElse { file.name }
        if (mode == EditorMode.Edit) enterReadMode()
        pendingAssetTransfer = AssetTransfer(source, assetPath)
        noteAdapter.setAssetPastePending(true)
        getSystemService<ClipboardManager>()?.setPrimaryClip(
            ClipData.newPlainText(label.ifBlank { file.name }, source)
        )
        if (cut) {
            val removedCount = document.removeAssetBlock(lineIndex)
            activeLine = activeLineAfterRemoval(activeLine, lineIndex, removedCount)
            lastActiveLine = lastActiveLine.coerceAtMost(document.size - 1)
            recordHistory(MarkdownHistoryKind.Structural, activeLine, 0)
            refreshRows()
            scheduleSave()
        }
        Toast.makeText(
            this,
            if (cut) R.string.asset_cut else R.string.asset_copied,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showPasteAt(targetLine: Int?) {
        val clipboardText = clipboardText()
        if (pendingAssetTransfer == null && clipboardText.isNullOrEmpty()) {
            Toast.makeText(this, R.string.nothing_to_paste, Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setItems(arrayOf(getString(R.string.paste))) { _, _ ->
                pasteAt(targetLine, clipboardText)
            }
            .show()
    }

    private fun pasteAt(targetLine: Int?, clipboardText: String?) {
        val stagedTransfer = pendingAssetTransfer
        val transfer = stagedTransfer?.takeIf { pending ->
            clipboardText == null || clipboardText == pending.source
        }
        if (stagedTransfer != null && transfer == null) clearAssetTransfer()
        val target = targetLine?.coerceIn(0, document.size - 1)
        val source = transfer?.source ?: clipboardText.orEmpty()
        if (source.isEmpty()) return
        if (transfer == null) {
            val assetPath = source.lineSequence().firstOrNull()
                ?.let(MarkdownAssetParser::parseAssetEmbed)
                ?.relativePath
            if (assetPath != null && workspace.resolveAsset(assetPath) == null) {
                Toast.makeText(this, R.string.asset_clipboard_unavailable, Toast.LENGTH_LONG).show()
                return
            }
        }

        val sizeBeforePaste = document.size
        val pasted = document.pasteAt(target, source)
        val insertedLineCount = document.size - sizeBeforePaste
        activeLine = activeLine?.let { active ->
            if (insertedLineCount > 0 && active >= pasted.first) {
                active + insertedLineCount
            } else active
        }
        lastActiveLine = lastActiveLine.coerceAtMost(document.size - 1)
        if (transfer != null) clearAssetTransfer()
        recordHistory(MarkdownHistoryKind.Structural, activeLine, 0)
        refreshRows()
        scheduleSave()
        Toast.makeText(this, R.string.pasted, Toast.LENGTH_SHORT).show()
    }

    private fun pasteAtBoundary(boundaryIndex: Int) {
        val transfer = pendingAssetTransfer ?: run {
            noteAdapter.setAssetPastePending(false)
            return
        }
        val boundary = boundaryIndex.coerceIn(0, document.size)
        if (workspace.resolveAsset(transfer.assetPath) == null) {
            clearAssetTransfer()
            Toast.makeText(this, R.string.asset_clipboard_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        val pasted = document.pasteAtInsertion(boundary, transfer.source)
        val insertedLineCount = pasted.count()
        activeLine = activeLine?.let { active ->
            if (active >= pasted.first) active + insertedLineCount else active
        }
        lastActiveLine = lastActiveLine.coerceAtMost(document.size - 1)
        clearAssetTransfer()
        recordHistory(MarkdownHistoryKind.Structural, activeLine, 0)
        refreshRows()
        scheduleSave()
        Toast.makeText(this, R.string.pasted, Toast.LENGTH_SHORT).show()
    }

    private fun clearAssetTransfer() {
        pendingAssetTransfer = null
        if (::noteAdapter.isInitialized) noteAdapter.setAssetPastePending(false)
    }

    private fun showPasteAtBoundary(boundaryIndex: Int) {
        if (pendingAssetTransfer == null) return
        MaterialAlertDialogBuilder(this)
            .setItems(arrayOf(getString(R.string.paste))) { _, _ ->
                pasteAtBoundary(boundaryIndex)
            }
            .show()
    }

    private fun clipboardText(): String? {
        val clipboard = getSystemService<ClipboardManager>() ?: return null
        if (!clipboard.hasPrimaryClip()) return null
        return clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
    }

    private fun confirmDeleteAsset(lineIndex: Int, file: File) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.remove_inserted_file)
            .setMessage(getString(R.string.remove_inserted_file_confirmation, file.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteAsset(lineIndex, file) }
            .show()
    }

    private fun deleteAsset(lineIndex: Int, file: File) {
        if (lineIndex !in 0 until document.size) return
        updateHistoryFocus()
        val removedCount = document.removeAssetBlock(lineIndex)
        activeLine = activeLineAfterRemoval(activeLine, lineIndex, removedCount)
        lastActiveLine = lastActiveLine.coerceAtMost(document.size - 1)
        recordHistory(MarkdownHistoryKind.Structural, activeLine, 0)
        cleanupUnreferencedAssets(listOf(file))
        refreshRows()
        scheduleSave()
    }

    private fun cleanupRemovedImages(relativePaths: List<String>) {
        if (relativePaths.isEmpty()) return
        cleanupUnreferencedAssets(relativePaths.mapNotNull(workspace::resolveAsset))
    }

    private fun cleanupUnreferencedAssets(files: List<File>) {
        if (files.isEmpty()) return
        val remainingMarkdown = document.markdown()
        val retainedClipboardReference = listOfNotNull(
            pendingAssetTransfer?.source,
            clipboardText(),
            history.retainedMarkdown()
        ).joinToString("\n")
        io.execute {
            synchronized(workspaceLock) {
                files.distinct().forEach { file ->
                    runCatching {
                        workspace.deleteAssetIfUnreferenced(
                            file,
                            "$remainingMarkdown\n$retainedClipboardReference"
                        )
                    }
                }
            }
        }
    }

    private fun activeLineAfterRemoval(active: Int?, start: Int, count: Int): Int? =
        active?.let {
            when {
                it >= start + count -> it - count
                it >= start -> start.coerceAtMost(document.size - 1)
                else -> it
            }
        }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when {
                keyCode == KeyEvent.KEYCODE_Z && event.isShiftPressed -> redo()
                keyCode == KeyEvent.KEYCODE_Z -> undo()
                keyCode == KeyEvent.KEYCODE_Y -> redo()
                else -> return super.onKeyDown(keyCode, event)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStart() {
        super.onStart()
        if (!hasStarted) {
            hasStarted = true
            return
        }
        if (!::document.isInitialized || !::workspace.isInitialized) return
        reloadIfChangedExternally()
    }

    override fun onStop() {
        super.onStop()
        if (!::document.isInitialized || !::workspace.isInitialized || noteRemovedExternally) return
        commitTitleRename()
        val markdown = document.markdown()
        val generation = documentGeneration
        io.execute {
            persist(markdown, generation)
            runCatching { SharedStorageManager(applicationContext).syncIfConfigured() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingCapture?.let { outState.putString(STATE_PENDING_CAPTURE, it.path) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        saveTask?.let(main::removeCallbacks)
        deleteRefreshTask?.let(main::removeCallbacks)
        previewScaleTask?.let(main::removeCallbacks)
        dismissPluginProgress()
        pluginResultGate.invalidate(UUID.randomUUID().toString())
        if (::pluginHost.isInitialized) pluginHost.close()
        if (::noteAdapter.isInitialized) noteAdapter.close()
        io.shutdown()
        super.onDestroy()
    }

    private enum class EditorMode { Read, Edit }

    private data class AssetTransfer(
        val source: String,
        val assetPath: String
    )

    companion object {
        private const val DISABLED_ALPHA = 0.38f
        private const val SAVE_DELAY_MS = 350L
        private const val DELETE_REFRESH_DEBOUNCE_MS = 220L
        private const val PREVIEW_SCALE_DEBOUNCE_MS = 100L
        private const val EXTRA_FOLDER_NAMES = "folder_names"
        private const val EXTRA_NOTE_NAME = "note_name"
        private const val MAX_PREVIEW_CHARS = 30_000
        // Translucent so the same tint reads on light and dark themes.
        private const val DIFF_ADDED_BACKGROUND = 0x4D3FB950
        private const val DIFF_REMOVED_BACKGROUND = 0x4DF85149
        const val EXTRA_IMPORT_URIS = "com.mlevngr.inknote.extra.IMPORT_URIS"
        const val EXTRA_SHARED_TEXT = "com.mlevngr.inknote.extra.SHARED_TEXT"
        private const val STATE_PENDING_CAPTURE = "pending_capture"
        private const val CAMERA_DIRECTORY = "camera"
        private const val MAX_PICKED_MEDIA = 50
        private const val INSERT_MEDIA = 1
        private const val INSERT_CAMERA = 2
        private const val INSERT_FILES = 3
        fun intent(
            context: android.content.Context,
            folderLocation: FolderLocation,
            noteName: String
        ): Intent =
            Intent(context, EditorActivity::class.java)
                .putStringArrayListExtra(EXTRA_FOLDER_NAMES, ArrayList(folderLocation.names))
                .putExtra(EXTRA_NOTE_NAME, noteName)

        val DEFAULT_NOTE = """
            阅读模式没有光标，所有内容都是渲染结果。

            点击右上角编辑图标进入编辑模式；只有光标所在行显示 Markdown 源码。

            使用链接形状的插入按钮选择图片、PDF 或其他文件，文件会复制到笔记内部。
        """.trimIndent()
    }
}
