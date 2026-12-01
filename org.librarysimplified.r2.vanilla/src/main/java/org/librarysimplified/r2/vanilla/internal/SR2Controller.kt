package org.librarysimplified.r2.vanilla.internal

import android.app.Application
import android.content.res.Resources
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.reactivex.Observable
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.jcip.annotations.GuardedBy
import org.joda.time.DateTime
import org.librarysimplified.r2.api.SR2BookMetadata
import org.librarysimplified.r2.api.SR2Bookmark
import org.librarysimplified.r2.api.SR2Bookmark.Type.EXPLICIT
import org.librarysimplified.r2.api.SR2Bookmark.Type.LAST_READ
import org.librarysimplified.r2.api.SR2Command
import org.librarysimplified.r2.api.SR2ControllerConfiguration
import org.librarysimplified.r2.api.SR2ControllerType
import org.librarysimplified.r2.api.SR2Event
import org.librarysimplified.r2.api.SR2Event.SR2BookmarkEvent.SR2BookmarkCreated
import org.librarysimplified.r2.api.SR2Event.SR2BookmarkEvent.SR2BookmarkDeleted
import org.librarysimplified.r2.api.SR2Event.SR2CommandEvent.SR2CommandEventCompleted.SR2CommandExecutionFailed
import org.librarysimplified.r2.api.SR2Event.SR2CommandEvent.SR2CommandEventCompleted.SR2CommandExecutionSucceeded
import org.librarysimplified.r2.api.SR2Event.SR2CommandEvent.SR2CommandExecutionRunningLong
import org.librarysimplified.r2.api.SR2Event.SR2CommandEvent.SR2CommandExecutionStarted
import org.librarysimplified.r2.api.SR2Event.SR2CommandEvent.SR2CommandSearchResults
import org.librarysimplified.r2.api.SR2Event.SR2ExternalLinkSelected
import org.librarysimplified.r2.api.SR2Event.SR2ReadingPositionChanged
import org.librarysimplified.r2.api.SR2Locator
import org.librarysimplified.r2.api.SR2Locator.SR2LocatorChapterEnd
import org.librarysimplified.r2.api.SR2Locator.SR2LocatorPercent
import org.librarysimplified.r2.api.SR2PrintPageEntry
import org.librarysimplified.r2.api.SR2Theme
import org.librarysimplified.r2.ui_thread.SR2UIThread
import org.librarysimplified.r2.vanilla.BuildConfig
import org.librarysimplified.r2.vanilla.R
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Href
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.publication.services.protectionError
import org.readium.r2.shared.publication.services.search.SearchIterator
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.ErrorException
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.asset.DefaultArchiveOpener
import org.readium.r2.shared.util.asset.DefaultFormatSniffer
import org.readium.r2.shared.util.asset.DefaultResourceFactory
import org.readium.r2.shared.util.data.asInputStream
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * The default R2 controller implementation.
 */

internal class SR2Controller private constructor(
  override val configuration: SR2ControllerConfiguration,
  private val publication: Publication,
  private val assetRetriever: AssetRetriever,
  /*
   * All navigation changes are implemented by first having the code atomically set the
   * _navigation intent_, and then running a command that satisfies this intent by either
   * opening a new chapter in the webview, scrolling the webview, or both.
   */
  @Volatile private var currentNavigationIntent: SR2Locator,
  private val navigationGraph: SR2NavigationGraph,
) : SR2ControllerType {
  companion object {
    const val PREFIX_PUBLICATION =
      "https://org.librarysimplified.r2/publication/"
    const val PREFIX_ASSETS =
      "https://org.librarysimplified.r2/assets/"

    private val LEADING_SLASHES =
      Pattern.compile("^/+")

    private val logger =
      LoggerFactory.getLogger(SR2Controller::class.java)

    /**
     * Create a new controller based on the given configuration.
     */

    fun create(
      context: Application,
      configuration: SR2ControllerConfiguration,
    ): SR2ControllerType {
      val bookFile = configuration.bookFile
      this.logger.debug("Creating controller for {}", bookFile)

      val httpClient =
        DefaultHttpClient(userAgent = "${BuildConfig.LIBRARY_PACKAGE_NAME}/${BuildConfig.R2_VERSION_NAME}")
      val assetRetriever =
        AssetRetriever(
          DefaultResourceFactory(context.contentResolver, httpClient),
          DefaultArchiveOpener(),
          DefaultFormatSniffer(
            listOf(SVGSniffer(), OTFSniffer()),
          ),
        )

      val publicationParser =
        DefaultPublicationParser(
          context = context,
          httpClient = httpClient,
          assetRetriever = assetRetriever,
          pdfFactory = SR2NoPDFFactory,
        )
      val publicationOpener =
        PublicationOpener(
          publicationParser = publicationParser,
          contentProtections = configuration.contentProtections,
          onCreatePublication = {
          },
        )

      val publication =
        runBlocking {
          publicationOpener.open(
            asset = configuration.bookFile,
            credentials = null,
            allowUserInteraction = true,
          )
        }.getOrElse {
          throw IOException("Failed to open EPUB", ErrorException(it))
        }

      if (publication.isRestricted) {
        val protectionError = publication.protectionError
        if (protectionError != null) {
          throw IOException("Failed to unlock EPUB", ErrorException(protectionError))
        } else {
          throw IOException("Failed to unlock EPUB")
        }
      }

      if (publication.readingOrder.isEmpty()) {
        throw IOException("Publication has no chapters!")
      }

      this.logger.debug("Publication title: {}", publication.metadata.title)

      /*
       * If the list of bookmarks used to open the controller contains a "last read" position,
       * set this as the initial position for the controller.
       */

      val navigationGraph =
        SR2NavigationGraphs.create(publication)

      if (configuration.initialBookmarks.isNotEmpty()) {
        configuration.initialBookmarks.forEachIndexed { index, bookmark ->
          this.logger.debug("Bookmark [{}]: {}", index, bookmark)
        }
      } else {
        this.logger.debug("No bookmarks provided.")
      }

      val lastRead =
        configuration.initialBookmarks.find { bookmark -> bookmark.type == LAST_READ }

      val navigationIntent =
        if (lastRead != null) {
          this.logger.debug("LastRead: Attempting to start from {}", lastRead)
          lastRead.locator
        } else {
          this.logger.debug("LastRead: No last-read position, starting from start of book.")
          SR2LocatorPercent.create(
            chapterHref =
              navigationGraph
                .start()
                .node.navigationPoint.locator.chapterHref,
            chapterProgress = 0.0,
          )
        }

      this.logger.debug("Navigation: Intent starting at {}", navigationIntent)

      return SR2Controller(
        configuration = configuration,
        publication = publication,
        assetRetriever = assetRetriever,
        navigationGraph = navigationGraph,
        currentNavigationIntent = navigationIntent,
      )
    }
  }

  @Volatile
  private var latestPositionEvent: SR2ReadingPositionChanged? = null
  private val errorAttributes =
    ConcurrentHashMap<String, String>()
  private val subscriptions =
    CompositeDisposable()
  private val logger =
    LoggerFactory.getLogger(SR2Controller::class.java)
  private val coroutineScope: CoroutineScope =
    CoroutineScope(Dispatchers.Main)

  /*
   * A single threaded command executor. The purpose of this executor is to accept
   * commands from multiple threads and ensure that the commands are executed serially.
   */

  private val queueExecutor =
    Executors.newSingleThreadExecutor { runnable ->
      val thread = Thread(runnable)
      thread.name = "org.librarysimplified.r2.vanilla.commandQueue"
      thread
    }

  private val closed = AtomicBoolean(false)

  @OptIn(ExperimentalReadiumApi::class)
  private var searchIterator: SearchIterator? = null

  @Volatile
  private var searchingTerms = ""

  @Volatile
  private var themeMostRecent: SR2Theme =
    this.configuration.theme

  private val eventSubject: Subject<SR2Event> =
    PublishSubject
      .create<SR2Event>()
      .toSerialized()

  private val webViewConnectionLock = Any()

  @GuardedBy("webViewConnectionLock")
  private var webViewConnection: SR2WebViewConnectionType? = null

  override val bookMetadata: SR2BookMetadata =
    SR2Books.makeMetadata(
      publication = this.publication,
      bookId = this.configuration.bookId,
    )

  @Volatile
  private var currentBookProgress: Double? = 0.0

  @Volatile
  private var bookmarks = this.configuration.initialBookmarks.toList()

  @Volatile
  private var uiVisible: Boolean = true

  private var lastQuery = ""

  init {
    this.publication.metadata.identifier
      ?.let { x -> this.errorAttributes.put("Book ID", x) }
    this.publication.metadata.title
      ?.let { x -> this.errorAttributes.put("Book Title", x) }

    this.subscriptions.add(
      this.eventSubject.subscribe { event -> this.logger.trace("event: {}", event) },
    )

    this.subscriptions.add(
      this.eventSubject
        .ofType(SR2ReadingPositionChanged::class.java)
        .distinctUntilChanged()
        .throttleLast(1, TimeUnit.SECONDS)
        .subscribe(this::updateBookmarkLastRead),
    )

    this.logger.debug(
      "[0x{}] Controller: Now Open {}",
      Integer.toUnsignedString(this.hashCode(), 16),
      this,
    )
  }

  private fun updateBookmarkLastRead(position: SR2ReadingPositionChanged) {
    this.queueExecutor.execute {
      val newBookmark =
        SR2Bookmark(
          date = DateTime.now(),
          type = LAST_READ,
          title = position.chapterTitle.orEmpty(),
          locator = position.locator,
          bookProgress = position.bookProgress,
          uri = null,
        )

      val newBookmarks = this.bookmarks.toMutableList()
      newBookmarks.removeAll { bookmark -> bookmark.type == LAST_READ }
      newBookmarks.add(newBookmark)
      this.bookmarks = newBookmarks.distinct().toList()
      this.publishEvent(SR2BookmarkCreated(newBookmark))
    }
  }

  private fun executeInternalCommand(command: SR2CommandSubmission): CompletableFuture<*> {
    this.logger.debug("{} Executing {}", this.name(), command)

    if (this.closed.get()) {
      this.logger.debug("{} Executor has been shut down", this.name())
      return CompletableFuture.completedFuture(Unit)
    }

    return this.executeCommandSubmission(command)
  }

  private fun executeCommandSubmission(command: SR2CommandSubmission): CompletableFuture<*> =
    when (val apiCommand = command.command) {
      is SR2Command.OpenChapter -> {
        this.executeCommandOpenChapter(command, apiCommand)
      }

      SR2Command.OpenPageNext -> {
        this.executeCommandOpenPageNext()
      }

      SR2Command.OpenChapterNext -> {
        this.executeCommandOpenChapterNext(command)
      }

      SR2Command.OpenPagePrevious -> {
        this.executeCommandOpenPagePrevious()
      }

      is SR2Command.OpenChapterPrevious -> {
        this.executeCommandOpenChapterPrevious(command)
      }

      SR2Command.Refresh -> {
        this.executeCommandRefresh(command)
      }

      SR2Command.BookmarkCreate -> {
        this.executeCommandBookmarkCreate()
      }

      is SR2Command.BookmarkDelete -> {
        this.executeCommandBookmarkDelete(apiCommand)
      }

      is SR2Command.ThemeSet -> {
        this.executeCommandThemeSet(command, apiCommand)
      }

      is SR2Command.OpenPrintPage -> {
        this.executeCommandOpenPrintPage(command, apiCommand)
      }

      is SR2Command.OpenLink -> {
        this.executeCommandOpenLink(apiCommand)
      }

      is SR2Command.Search -> {
        this.executeCommandSearch(apiCommand)
      }

      is SR2Command.CancelSearch -> {
        this.executeCommandCancelSearch()
      }

      is SR2Command.HighlightTerms -> {
        this.executeCommandHighlightTerms(apiCommand)
      }

      SR2Command.HighlightCurrentTerms -> {
        this.executeCommandHighlightCurrentTerms()
      }
    }

  private fun executeCommandBookmarkDelete(apiCommand: SR2Command.BookmarkDelete): CompletableFuture<*> {
    val target = apiCommand.bookmark
    return when (target.type) {
      EXPLICIT -> {
        this.bookmarks = this.bookmarks.filter { existing -> existing != apiCommand.bookmark }
        this.publishEvent(SR2BookmarkDeleted(apiCommand.bookmark))
        CompletableFuture.completedFuture(Unit)
      }

      LAST_READ -> {
        CompletableFuture.completedFuture(Unit)
      }
    }
  }

  private fun executeCommandBookmarkCreate(): CompletableFuture<*> {
    val node =
      this.navigationGraph.findNavigationNode(this.currentNavigationIntent)
        ?: return CompletableFuture.completedFuture(Unit)

    val newBookmark =
      SR2Bookmark(
        date = DateTime.now(),
        type = SR2Bookmark.Type.EXPLICIT,
        title = node.node.title,
        locator = this.positionNow(),
        bookProgress = this.currentBookProgress,
        uri = null,
      )

    this.bookmarks =
      this.bookmarks
        .plus(newBookmark)
        .distinct()
        .toList()
    this.publishEvent(SR2BookmarkCreated(newBookmark))
    return CompletableFuture.completedFuture(Unit)
  }

  /**
   * Execute the [SR2Command.ThemeSet] command.
   */

  private fun executeCommandThemeSet(
    command: SR2CommandSubmission,
    apiCommand: SR2Command.ThemeSet,
  ): CompletableFuture<*> {
    this.publishCommandRunningLong(command)
    return this.executeThemeSet(this.waitForWebViewAvailability(), apiCommand.theme)
  }

  private fun executeThemeSet(
    viewConnection: SR2WebViewConnectionType,
    theme: SR2Theme,
  ): CompletableFuture<*> {
    this.themeMostRecent = theme

    val allFutures =
      CompletableFuture.allOf(
        viewConnection.executeJS { js -> js.setSettings(theme) }
      )

    allFutures.whenComplete { _, _ ->
      this.publishEvent(SR2Event.SR2ThemeChanged(theme))
    }
    return allFutures
  }

  /**
   * Execute the [SR2Command.Refresh] command.
   */

  private fun executeCommandRefresh(command: SR2CommandSubmission): CompletableFuture<*> = this.moveToSatisfyNavigationIntent(command)

  /**
   * Execute the [SR2Command.OpenChapterPrevious] command.
   */

  private fun executeCommandOpenChapterPrevious(command: SR2CommandSubmission): CompletableFuture<*> {
    val currentNode =
      this.navigationGraph.findNavigationNode(this.currentNavigationIntent)
        ?: return CompletableFuture.completedFuture(Unit)

    val previousNode =
      this.navigationGraph.findPreviousNode(currentNode.node)
        ?: return CompletableFuture.completedFuture(Unit)
    val locator = SR2LocatorChapterEnd.create(previousNode.navigationPoint.locator.chapterHref)
    this.setCurrentNavigationIntent(locator)
    return this.moveToSatisfyNavigationIntent(command)
  }

  /**
   * Execute the [SR2Command.OpenChapterNext] command.
   */

  private fun executeCommandOpenChapterNext(command: SR2CommandSubmission): CompletableFuture<*> {
    val currentNode =
      this.navigationGraph.findNavigationNode(this.currentNavigationIntent)
        ?: return CompletableFuture.completedFuture(Unit)

    val nextNode =
      this.navigationGraph.findNextNode(currentNode.node)
        ?: return CompletableFuture.completedFuture(Unit)

    this.setCurrentNavigationIntent(nextNode.navigationPoint.locator)
    return this.moveToSatisfyNavigationIntent(command)
  }

  /**
   * Execute the [SR2Command.OpenPagePrevious] command.
   */

  private fun executeCommandOpenPagePrevious(): CompletableFuture<*> {
    this.logger.debug("{} Navigation: Page Previous", this.name())
    return this.waitForWebViewAvailability().executeJS(SR2JavascriptAPIType::openPagePrevious)
  }

  /**
   * Execute the [SR2Command.HighlightTerms] command.
   */

  private fun executeCommandHighlightTerms(apiCommand: SR2Command.HighlightTerms): CompletableFuture<*> {
    if (this.searchingTerms.isBlank() && apiCommand.searchingTerms.isBlank()) {
      return CompletableFuture.completedFuture(Unit)
    }

    val clearHighlight = apiCommand.clearHighlight

    // if the searching terms are blank, it means the user wants to clear the current highlighted
    // terms, so we need to pass those same highlighted terms
    val future =
      if (apiCommand.searchingTerms.isBlank()) {
        val currentTerms = this.searchingTerms
        this
          .waitForWebViewAvailability()
          .executeJS { js -> js.highlightSearchingTerms(currentTerms, clearHighlight) }
      } else {
        this
          .waitForWebViewAvailability()
          .executeJS { js -> js.highlightSearchingTerms(apiCommand.searchingTerms, clearHighlight) }
      }
    this.searchingTerms = apiCommand.searchingTerms

    return future
  }

  /**
   * Execute the [SR2Command.HighlightCurrentTerms] command.
   */

  private fun executeCommandHighlightCurrentTerms(): CompletableFuture<*> {
    if (this.searchingTerms.isBlank()) {
      return CompletableFuture.completedFuture(Unit)
    }
    return this
      .waitForWebViewAvailability()
      .executeJS { js ->
        js.highlightSearchingTerms(
          searchingTerms = this.searchingTerms,
          clearHighlight = false,
        )
      }
  }

  /**
   * Execute the [SR2Command.OpenPageNext] command.
   */

  private fun executeCommandOpenPageNext(): CompletableFuture<*> {
    this.logger.debug("{} Navigation: Page Next", this.name())
    return this.waitForWebViewAvailability().executeJS(SR2JavascriptAPIType::openPageNext)
  }

  /**
   * Execute the [SR2Command.OpenChapter] command.
   */

  private fun executeCommandOpenChapter(
    command: SR2CommandSubmission,
    apiCommand: SR2Command.OpenChapter,
  ): CompletableFuture<*> {
    this.navigationGraph.findNavigationNode(apiCommand.locator)
      ?: return CompletableFuture.completedFuture(Unit)

    this.setCurrentNavigationIntent(apiCommand.locator)
    return this.moveToSatisfyNavigationIntent(command)
  }

  /**
   * Execute the [SR2Command.OpenPrintPage] command.
   *
   * Resolves the page label to a print page entry from the publication's page-list.
   * If an exact match is found, navigates to that page break.
   * If no exact match exists, navigates to the nearest preceding page.
   */

  private fun executeCommandOpenPrintPage(
    command: SR2CommandSubmission,
    apiCommand: SR2Command.OpenPrintPage,
  ): CompletableFuture<*> {
    val printPages = this.bookMetadata.printPages
    if (printPages.isEmpty()) {
      this.logger.debug("{} No print page list available", this.name())
      return CompletableFuture.completedFuture(Unit)
    }

    val targetPage =
      findPrintPageEntry(printPages, apiCommand.pageLabel)
        ?: return CompletableFuture.completedFuture(Unit)

    val locator =
      SR2Locator.SR2LocatorPercent.create(
        chapterHref = targetPage.href,
        chapterProgress = 0.0,
      )

    this.setCurrentNavigationIntent(locator)
    return this.moveToSatisfyNavigationIntent(command)
  }

  /**
   * Find a print page entry by label.
   *
   * First attempts an exact match. If no exact match is found, returns the
   * nearest preceding page (the last page whose label sorts before the requested label).
   *
   * For numeric labels, sorting is by numeric value. For non-numeric labels (roman numerals,
   * letters), sorting is lexicographic.
   */

  private fun findPrintPageEntry(
    printPages: List<SR2PrintPageEntry>,
    pageLabel: String,
  ): SR2PrintPageEntry? {
    // Exact match
    val exact = printPages.find { it.label == pageLabel }
    if (exact != null) {
      return exact
    }

    // Determine if the labels are numeric for proper ordering
    val isNumeric = pageLabel.toIntOrNull() != null

    val nearestPreceding =
      if (isNumeric) {
        val wantValue = pageLabel.toInt()
        printPages
          .filter { it.label.toIntOrNull() != null }
          .filter { it.label.toInt() < wantValue }
          .maxByOrNull { it.label.toInt() }
      } else {
        printPages
          .filter { it.label < pageLabel }
          .maxByOrNull { it.label }
      }

    return nearestPreceding ?: printPages.first()
  }

  /**
   * Execute the [SR2Command.OpenLink] command.
   */

  private fun executeCommandOpenLink(apiCommand: SR2Command.OpenLink): CompletableFuture<*> {
    try {
      /*
       * Determine if the link is an internal EPUB link. If it is, translate it to an "open chapter"
       * command. This may not be completely precise if the link contains an optional '#' fragment.
       */

      val link = apiCommand.link
      if (apiCommand.link.startsWith(PREFIX_PUBLICATION)) {
        val target = Href(link.removePrefix(PREFIX_PUBLICATION))!!
        this.submitCommand(SR2Command.OpenChapter(SR2LocatorPercent.create(target, 0.0)))
        return CompletableFuture.completedFuture(Unit)
      }

      this.publishEvent(SR2ExternalLinkSelected(apiCommand.link))
      return CompletableFuture.completedFuture(Unit)
    } catch (e: Exception) {
      this.logger.error("{} executeCommandOpenLink: {}: ", this.name(), apiCommand.link, e)
      this.publishEvent(
        SR2Event.SR2Error.SR2ChapterNonexistent(
          chapterHref = apiCommand.link,
          message = e.message ?: "Unable to open chapter ${apiCommand.link}",
        ),
      )
      val future = CompletableFuture<Unit>()
      future.completeExceptionally(e)
      return future
    }
  }

  @OptIn(ExperimentalReadiumApi::class)
  private fun executeCommandSearch(command: SR2Command.Search): CompletableFuture<*> {
    val searchQuery = command.searchQuery
    if (searchQuery != this.lastQuery) {
      this.coroutineScope.launch {
        this@SR2Controller.searchIterator =
          this@SR2Controller.publication.search(searchQuery)
        this@SR2Controller.publishEvent(
          SR2CommandSearchResults(command, this@SR2Controller.searchIterator),
        )
      }
    }

    this.lastQuery = searchQuery
    return CompletableFuture.completedFuture(Unit)
  }

  @OptIn(ExperimentalReadiumApi::class)
  private fun executeCommandCancelSearch(): CompletableFuture<*> {
    this.coroutineScope.launch {
      this@SR2Controller.searchIterator?.close()
      this@SR2Controller.searchIterator = null
    }
    return CompletableFuture.completedFuture(Unit)
  }

  /**
   * Load the node for the given locator, and set the reading position appropriately.
   */

  private fun moveToSatisfyNavigationIntent(command: SR2CommandSubmission): CompletableFuture<*> {
    return try {
      this.logger.debug(
        "{} Navigation: Move to {}",
        this.name(),
        this.currentNavigationIntent,
      )
      this.publishCommandRunningLong(command)

      val connection =
        this.waitForWebViewAvailability()
      val chapterURL =
        this.currentNavigationIntent.chapterHref.toString()

      /*
       * If we pass a URL with a fragment into the web view, this will result in
       * a URL with a fragment going into the underlying DRM engine, and this causes
       * Adobe DRM to go insane and fail to decrypt.
       *
       * Additionally, leading slashes are removed as this can cause an "absolute" URL
       * to be resolved against the absolute URL [PREFIX_PUBLICATION]. This tends to result
       * in URLs missing the "publication" path element.
       */

      val chapterURLWithoutFragment =
        chapterURL.substringBefore('#')
      val chapterWithoutSlashes =
        LEADING_SLASHES
          .matcher(chapterURLWithoutFragment)
          .replaceFirst("")
      val resolvedURL =
        URI(PREFIX_PUBLICATION).resolve(chapterWithoutSlashes)

      this.logger.debug("Translated {} to {}", chapterURL, resolvedURL)

      /*
       * The order of operations performed here is significant:
       *
       * 1. The URL must be opened first.
       * 2. After opening, the theme must be set. The reason the theme must be set is that the theme
       *    affects pagination due to setting font families and sizes. If the webview is being restored, then
       *    the position to which it is being restored will have been generated when the theme was active, and
       *    if we try to restore a position _before_ the theme is restored, then we'll end up scrolling to the
       *    wrong position.
       * 3. Finally, the actual position is set.
       */

      val openFuture =
        connection
          .openURL(resolvedURL.toString())
          .handle { _, exception ->
            if (exception != null) {
              this.logger.debug("{} Failed to completely open URL: ", this.name(), exception)
            }
          }.thenCompose {
            this.executeThemeSet(connection, this.themeNow())
          }.handle { _, exception ->
            if (exception != null) {
              this.logger.debug("{} Failed to set theme: ", this.name(), exception)
            }
          }.thenCompose {
            this.executeLocatorSet(connection, this.currentNavigationIntent)
          }.handle { _, exception ->
            if (exception != null) {
              this.logger.debug(
                "{} Failed to scroll to navigation intent: ",
                this.name(),
                exception,
              )
            }
          }

      /*
       * If there's a fragment, attempt to scroll to it.
       */

      val scrollFuture =
        when (val fragment = chapterURL.substringAfter('#', "")) {
          "" -> {
            openFuture
          }

          else -> {
            openFuture
              .thenCompose {
                connection.executeJS { js -> js.scrollToId(fragment) }
              }.handle { _, exception ->
                if (exception != null) {
                  this.logger.debug("{} Failed to scroll to fragment ID: ", this.name(), exception)
                }
              }
          }
        }

      return scrollFuture
    } catch (e: Exception) {
      this.logger.error(
        "{} moveToSatisfyNavigationIntent: {}: ",
        this.name(),
        this.currentNavigationIntent.chapterHref,
        e,
      )
      this.publishEvent(
        SR2Event.SR2Error.SR2ChapterNonexistent(
          chapterHref = this.currentNavigationIntent.chapterHref.toString(),
          message =
            e.message
              ?: "Unable to open chapter ${this.currentNavigationIntent.chapterHref}",
        ),
      )
      val future = CompletableFuture<Any>()
      future.completeExceptionally(e)
      return future
    }
  }

  private fun executeLocatorSet(
    connection: SR2WebViewConnectionType,
    locator: SR2Locator,
  ): CompletableFuture<*> {
    this.logger.debug("{} executeLocatorSet: {}", this.name(), locator)

    return when (locator) {
      is SR2LocatorPercent -> {
        connection.executeJS { js -> js.setProgression(locator.chapterProgress) }
      }

      is SR2LocatorChapterEnd -> {
        connection.executeJS { js -> js.openPageLast() }
      }
    }
  }

  private fun getBookProgress(chapterProgress: Double): Double? {
    require(chapterProgress >= 0 && chapterProgress <= 1) {
      "Progress must be in [0, 1]; was $chapterProgress"
    }

    val currentNode =
      this.navigationGraph.findNavigationNode(this.currentNavigationIntent)
        ?: return null

    if (currentNode.node !is SR2NavigationNode.SR2NavigationReadingOrderNode) {
      return null
    }

    val currentIndex = currentNode.node.index
    val chapterCount = this.publication.readingOrder.size

    val result = ((currentIndex + 1 * chapterProgress) / chapterCount)
    this.logger.debug(
      "{} BookProgress: $result = ($currentIndex + 1 * $chapterProgress) / $chapterCount",
      this.name(),
    )
    return result
  }

  /**
   * Compute an abstract, book-wide page estimate using Readium 2's pre-computed
   * positions. Unlike the WebView-rendered chapter page numbers, this metric ignores dynamic
   * factors like font size, CSS, and viewport dimensions. It is useful for providing a stable
   * "Page X of Y" estimate across the entire book.
   *
   * For fixed-layout publications, this returns the actual position-based page number
   * from the EPUB metadata. For reflowable publications, it returns the cumulative
   * position index across all chapters.
   */

  private suspend fun getAbstractBookPage(chapterProgress: Double): Pair<Int, Int>? {
    val currentNode =
      this.navigationGraph.findNavigationNode(this.currentNavigationIntent)
        ?: return null

    if (currentNode.node !is SR2NavigationNode.SR2NavigationReadingOrderNode) {
      return null
    }

    val indexInReadingOrder =
      currentNode.node.index
    val positionsByChapter =
      this.publication.positionsByReadingOrder()
    val currentChapterPositions =
      positionsByChapter[indexInReadingOrder]

    val positionIndex =
      (chapterProgress * currentChapterPositions.size)
        .toInt()
        .coerceIn(0, currentChapterPositions.size - 1)

    val pageCount =
      positionsByChapter.fold(0) { current, list -> current + list.size }

    return when (this@SR2Controller.publication.metadata.layout) {
      Layout.FIXED -> {
        val pageNumber = currentChapterPositions[positionIndex].locations.position!!
        Pair(pageNumber, pageCount)
      }

      else -> {
        val cumulativeOffset =
          positionsByChapter.subList(0, indexInReadingOrder).fold(0) { acc, list ->
            acc + list.size
          }
        val pageNumber =
          cumulativeOffset + positionIndex + 1

        Pair(pageNumber, pageCount)
      }
    }
  }

  /**
   * A receiver that accepts calls from the Javascript code running inside the current
   * WebView.
   */

  private inner class JavascriptAPIReceiver(
    private val webView: WebView,
  ) : SR2JavascriptAPIReceiverType {
    @android.webkit.JavascriptInterface
    override fun onReadingPositionChanged(
      chapterProgress: Double,
      currentPage: Int,
      pageCount: Int,
    ) {
      val controller = this@SR2Controller
      controller.logger.debug(
        "{} onReadingPositionChanged: {} {} {}",
        controller.name(),
        chapterProgress,
        currentPage,
        pageCount,
      )

      controller.setCurrentNavigationIntent(
        when (val i = controller.currentNavigationIntent) {
          is SR2LocatorChapterEnd -> {
            i
          }

          is SR2LocatorPercent -> {
            SR2LocatorPercent.create(
              i.chapterHref,
              chapterProgress,
            )
          }
        },
      )

      controller.coroutineScope.launch {
        controller.currentBookProgress =
          controller.getBookProgress(chapterProgress)

        val estimate =
          controller.getAbstractBookPage(chapterProgress)
        val currentTarget =
          controller.navigationGraph.findNavigationNode(controller.currentNavigationIntent)

        if (currentTarget != null) {
          val targetHref =
            currentTarget.node.navigationPoint.locator.chapterHref
          val targetTitle =
            currentTarget.node.title
          val newEvent =
            SR2ReadingPositionChanged(
              chapterHref = targetHref,
              chapterTitle = targetTitle,
              chapterProgress = chapterProgress,
              currentPage = currentPage,
              pageCount = pageCount,
              bookProgress = controller.currentBookProgress,
              estimatedBookPageCurrent = estimate?.first,
              estimatedBookPageTotal = estimate?.second,
            )
          controller.latestPositionEvent = newEvent
          controller.publishEvent(newEvent)
        } else {
          controller.logger.warn(
            "{} onReadingPositionChanged: currentTarget -> null",
            controller.name(),
          )
        }
      }
    }

    @android.webkit.JavascriptInterface
    override fun onWantChapterNext() {
      this@SR2Controller.logger.debug("onWantChapterNext")
      this@SR2Controller.submitCommand(SR2Command.OpenChapterNext)
    }

    @android.webkit.JavascriptInterface
    override fun onWantChapterPrevious() {
      this@SR2Controller.logger.debug("onWantChapterPrevious")
      this@SR2Controller.submitCommand(SR2Command.OpenChapterPrevious(atEnd = true))
    }

    @android.webkit.JavascriptInterface
    override fun onPageSetInitial() {
      this@SR2Controller.logger.debug("onPageSetInitial")
      this@SR2Controller.publishEvent(SR2Event.SR2PageSetRecalculating(0.0))
    }

    @android.webkit.JavascriptInterface
    override fun onPageSetCalculating(progress: Double) {
      this@SR2Controller.logger.debug("onPageSetCalculating: {}", progress)
      this@SR2Controller.publishEvent(SR2Event.SR2PageSetRecalculating(progress))
    }

    @android.webkit.JavascriptInterface
    override fun onPageSetReady(count: Double) {
      this@SR2Controller.logger.debug("onPageSetReady: {}", count)
      this@SR2Controller.publishEvent(SR2Event.SR2PageSetRecalculationFinished())
    }

    @android.webkit.JavascriptInterface
    override fun onGetViewportWidth(): Double {
      this@SR2Controller.logger.debug("onGetViewportWidth")
      return this.webView.width.toDouble()
    }

    @android.webkit.JavascriptInterface
    override fun onImageTapped(imageUrl: String?) {
      if (imageUrl.isNullOrBlank()) {
        return
      }
      this@SR2Controller.logger.debug("{} onImageTapped: {}", this@SR2Controller.name(), imageUrl)
      this@SR2Controller.publishEvent(SR2Event.SR2ImageTapped(imageUrl))
    }

    @android.webkit.JavascriptInterface
    override fun onLogError(
      message: String?,
      file: String?,
      line: String?,
    ) {
      this@SR2Controller.logger.error(
        "{} logError: {}:{}: {}",
        this@SR2Controller.name(),
        file,
        line,
        message,
      )
    }
  }

  private fun setCurrentNavigationIntent(locator: SR2Locator) {
    this.logger.debug(
      "{} Navigation: Intent is now {}",
      this.name(),
      locator,
    )
    this.currentNavigationIntent = locator
  }

  private fun submitCommandActual(command: SR2CommandSubmission) {
    this.logger.debug(
      "{} submitCommand: {}",
      this.name(),
      command,
    )

    try {
      this.queueExecutor.execute {
        this.publishCommandStart(command)
        val future = this.executeInternalCommand(command)
        try {
          try {
            future.get()
            this.publishCommandSucceeded(command)
          } catch (e: ExecutionException) {
            throw e.cause!!
          }
        } catch (e: SR2WebViewDisconnectedException) {
          this.logger.warn("{} Webview disconnected: could not execute {}", this.name(), command)
          this.publishEvent(SR2Event.SR2Error.SR2WebViewInaccessible("No web view is connected"))
          this.publishCommandFailed(command, e)
        } catch (e: Exception) {
          this.logger.error("{}: {}: ", this.name(), command, e)
          this.publishCommandFailed(command, e)
        }
      }
    } catch (e: Exception) {
      this.logger.error("{}: {}: ", this.name(), command, e)
      this.publishCommandFailed(command, e)
    }
  }

  /**
   * Publish an event to indicate that the current command is taking a long time to execute.
   */

  private fun publishCommandRunningLong(command: SR2CommandSubmission) {
    this.publishEvent(SR2CommandExecutionRunningLong(command.command))
  }

  private fun publishEvent(event: SR2Event) {
    try {
      this.eventSubject.onNext(event)
    } catch (e: Exception) {
      this.logger.error("{}: Could not submit event {}: ", this.name(), event, e)
    }
  }

  private fun publishCommandSucceeded(command: SR2CommandSubmission) {
    this.publishEvent(SR2CommandExecutionSucceeded(command.command))
  }

  private fun publishCommandFailed(
    command: SR2CommandSubmission,
    exception: Exception,
  ) {
    this.publishEvent(SR2CommandExecutionFailed(command.command, exception))
  }

  private fun publishCommandStart(command: SR2CommandSubmission) {
    this.publishEvent(SR2CommandExecutionStarted(command.command))
  }

  override val events: Observable<SR2Event> =
    this.eventSubject

  override fun submitCommand(command: SR2Command) = this.submitCommandActual(SR2CommandSubmission(command = command))

  override fun bookmarksNow(): List<SR2Bookmark> = this.bookmarks

  override fun positionNow(): SR2Locator = this.currentNavigationIntent

  override fun themeNow(): SR2Theme = this.themeMostRecent

  override fun uiVisibleNow(): Boolean = this.uiVisible

  override fun isBookmarkHere(): Boolean = this.findExplicitBookmarkForCurrentPosition() != null

  private fun findExplicitBookmarkForCurrentPosition(): SR2Bookmark? =
    this.bookmarks.find { bookmark ->
      bookmark.locator == this.currentNavigationIntent && bookmark.type == EXPLICIT
    }

  override fun bookmarkToggle() {
    val existing = this.findExplicitBookmarkForCurrentPosition()
    if (existing != null) {
      this.submitCommand(SR2Command.BookmarkDelete(existing))
    } else {
      this.submitCommand(SR2Command.BookmarkCreate)
    }
  }

  override fun isFixedLayout(): Boolean =
    when (this.publication.metadata.layout) {
      Layout.FIXED -> true
      Layout.REFLOWABLE -> false
      Layout.SCROLLED -> false
      null -> false
    }

  override fun whereAmI(resources: Resources): String {
    val mostRecent = this.latestPositionEvent
    if (mostRecent != null) {
      val bookPage =
        mostRecent.estimatedBookPageCurrent ?: mostRecent.currentPage ?: 0

      val builder = StringBuilder()
      builder.append(resources.getString(R.string.whereAmI_bookPage, bookPage))

      val title = mostRecent.chapterTitle
      if (title != null) {
        builder.append(resources.getString(R.string.whereAmI_chapter, title))
      }
      val bookProgress = mostRecent.bookProgressPercent
      if (bookProgress != null) {
        builder.append(resources.getString(R.string.whereAmI_bookProgress, bookProgress))
      }
      return builder.toString()
    }
    return ""
  }

  override fun viewConnect(webView: WebView) {
    this.logger.debug("{} viewConnect", this.name())

    val newConnection =
      SR2WebViewConnection.create(
        webView = webView,
        jsReceiver = this.JavascriptAPIReceiver(webView),
        commandQueue = this,
        uiExecutor = this.configuration.uiExecutor,
        layout = this.publication.metadata.layout ?: Layout.REFLOWABLE,
      )

    synchronized(this.webViewConnectionLock) {
      this.webViewConnection = newConnection
    }

    this.submitCommand(SR2Command.Refresh)
  }

  override fun viewerConnect(webView: WebView) {
    this.logger.debug("{} viewerConnect", this.name())

    webView.settings.javaScriptEnabled = false
    with(webView.settings) {
      setSupportZoom(true)
      setBuiltInZoomControls(false)
      setDisplayZoomControls(false)
    }

    webView.webViewClient =
      object : WebViewClient() {
        override fun shouldInterceptRequest(
          view: WebView?,
          request: WebResourceRequest?,
        ): WebResourceResponse? {
          try {
            if (request != null) {
              val url = request.url?.toString() ?: ""

              this@SR2Controller.logger.debug("{} viewerConnect shouldInterceptRequest: {}", this@SR2Controller.name(), url)

              if (url.startsWith(PREFIX_ASSETS)) {
                return this@SR2Controller.openAsset(url.removePrefix(PREFIX_ASSETS))
              }

              if (url.startsWith(PREFIX_PUBLICATION)) {
                return this@SR2Controller.openPublicationResource(url.removePrefix(PREFIX_PUBLICATION))
              }

              if (url.endsWith("favicon.ico")) {
                return WebResourceResponse(
                  "image/vnd.microsoft.icon",
                  null,
                  404,
                  "not found",
                  mapOf(),
                  ByteArrayInputStream(ByteArray(0)),
                )
              }
            }

            return super.shouldInterceptRequest(view, request)
          } catch (e: Throwable) {
            this@SR2Controller.logger.debug("{} viewerConnect shouldInterceptRequest: ", this@SR2Controller.name(), e)
            return super.shouldInterceptRequest(view, request)
          }
        }

        override fun onPageFinished(
          view: WebView,
          url: String,
        ) {
          this@SR2Controller.logger.debug("{} viewerConnect onPageFinished: {}", this@SR2Controller.name(), url)
          super.onPageFinished(view, url)
        }

        override fun onReceivedError(
          view: WebView,
          request: WebResourceRequest,
          error: android.webkit.WebResourceError,
        ) {
          this@SR2Controller.logger.error(
            "{} viewerConnect onReceivedError: {} {} {}",
            this@SR2Controller.name(),
            request.url,
            error.errorCode,
            error.description,
          )
          super.onReceivedError(view, request, error)
        }
      }
  }

  override fun viewDisconnect() {
    this.logger.debug("{} viewDisconnect", this.name())

    synchronized(this.webViewConnectionLock) {
      this.webViewConnection = null
    }
  }

  /**
   * Busy-wait for a web view connection.
   */

  private fun waitForWebViewAvailability(): SR2WebViewConnectionType {
    check(!SR2UIThread.isUIThread()) {
      "Waiting for the web view on the UI thread is not permitted."
    }

    while (true) {
      synchronized(this.webViewConnectionLock) {
        val webView = this.webViewConnection
        if (webView != null) {
          return webView
        }
      }

      try {
        Thread.sleep(5_00L)
      } catch (e: InterruptedException) {
        throw SR2WebViewDisconnectedException("No web view connection is available")
      }
    }
  }

  override fun close() {
    if (this.closed.compareAndSet(false, true)) {
      this.logger.debug("{} close", this.name())
      this.coroutineScope.cancel()

      try {
        this.subscriptions.dispose()
      } catch (e: Throwable) {
        this.logger.error("{} Could not dispose of subscriptions: ", this.name(), e)
      }

      try {
        this.viewDisconnect()
      } catch (e: Throwable) {
        this.logger.error("{} Could not disconnect view: ", this.name(), e)
      }

      try {
        this@SR2Controller.publication.close()
      } catch (e: Throwable) {
        this.logger.error("{} Could not close publication: ", this.name(), e)
      }

      try {
        this.queueExecutor.shutdown()
      } catch (e: Throwable) {
        this.logger.error("{} Could not stop command queue: ", this.name(), e)
      }

      try {
        this.eventSubject.onComplete()
      } catch (e: Throwable) {
        this.logger.error("{} Could not complete event stream: ", this.name(), e)
      }
    }
  }

  internal fun openAsset(path: String): WebResourceResponse {
    this.logger.debug("{} openAsset: {}", this.name(), path)

    val resourcePath =
      "/org/librarysimplified/r2/vanilla/readium/$path"
    val resourceURL =
      SR2Controller::class.java.getResource(resourcePath)
        ?: return WebResourceResponse(
          "text/plain",
          null,
          404,
          "not found",
          mapOf(),
          ByteArrayInputStream(ByteArray(0)),
        )

    return resourceURL.openStream().use { stream ->
      WebResourceResponse(
        this.guessMimeType(path),
        null,
        200,
        "OK",
        mapOf(),
        ByteArrayInputStream(stream.readBytes()),
      )
    }
  }

  private fun guessMimeType(path: String): String {
    val upper = path.uppercase()
    if (upper.endsWith(".CSS")) {
      return MediaType.CSS.toString()
    }
    if (upper.endsWith(".JS")) {
      return MediaType.JAVASCRIPT.toString()
    }
    if (upper.endsWith(".JSON")) {
      return MediaType.JSON.toString()
    }
    if (upper.endsWith(".TTF")) {
      return MediaType.TTF.toString()
    }
    if (upper.endsWith(".OTF")) {
      return MediaType.OTF.toString()
    }
    if (upper.endsWith(".HTML")) {
      return MediaType.HTML.toString()
    }
    if (upper.endsWith(".XHTML")) {
      return MediaType.XHTML.toString()
    }
    if (upper.endsWith(".WOFF")) {
      return MediaType.WOFF.toString()
    }
    if (upper.endsWith(".WOFF2")) {
      return MediaType.WOFF2.toString()
    }
    return "application/octet-stream"
  }

  internal fun openPublicationResource(path: String): WebResourceResponse? {
    this.logger.debug("{} openPublicationResource: {}", this.name(), path)

    this.errorAttributes.put("Resource Path", path)

    val urlPath = Url(path)
    if (urlPath == null) {
      val error =
        SR2CustomErrorPage.create(
          this.errorAttributes.toMap(),
          "We could not decode the given publication resource path.",
        )
      this.errorAttributes.forEach { (k, v) -> MDC.put(k, v) }
      this.logger.error("Could not decode publication resource path: {}", path)
      return error.toResourceResponse()
    }

    /*
     * Actually read the resource. This can result in calls made to various DRM systems
     * for decryption, and so can fail catastrophically.
     */

    val resourceValue: Resource =
      try {
        val r = this.publication.get(urlPath)
        if (r == null) {
          val error =
            SR2CustomErrorPage.create(
              this.errorAttributes.toMap(),
              "The book appears to be missing the requested resource.",
            )
          this.errorAttributes.forEach { (k, v) -> MDC.put(k, v) }
          this.logger.error("Could not retrieve publication resource for URL: {}", urlPath)
          return error.toResourceResponse()
        }
        r
      } catch (e: Throwable) {
        val error =
          SR2CustomErrorPage.create(
            this.errorAttributes.toMap(),
            "There was a problem retrieving a resource from the book; the book may be damaged.",
          )
        this.errorAttributes.forEach { (k, v) -> MDC.put(k, v) }
        this.logger.error("Could not read/decrypt publication resource.", e)
        return error.toResourceResponse()
      }

    return runBlocking {
      val c = this@SR2Controller
      when (val result = c.assetRetriever.retrieve(resourceValue)) {
        is Try.Failure -> {
          c.errorAttributes.put("Message", result.value.message)
          val error =
            SR2CustomErrorPage.create(
              c.errorAttributes.toMap(),
              "There was a problem reading the requested resource: ${result.value.message}",
            )
          c.errorAttributes.forEach { (k, v) -> MDC.put(k, v) }
          c.logger.error(
            "{} Failed to retrieve publication resource for {}: {}",
            c.name(),
            urlPath,
            result.value.message,
          )
          MDC.remove("Message")
          c.errorAttributes.remove("Message")
          error.toResourceResponse()
        }

        is Try.Success -> {
          val resourceInjected =
            SR2HtmlInjectingResource(
              publication = c.publication,
              mediaType = result.value.format.mediaType,
              resourceValue,
            )

          WebResourceResponse(
            result.value.format.mediaType
              .toString(),
            result.value.format.mediaType.charset
              ?.name(),
            200,
            "OK",
            null,
            resourceInjected.asInputStream(),
          )
        }
      }
    }
  }

  private fun name(): String = "[SR2Controller 0x${Integer.toUnsignedString(this.hashCode(), 16)}]"

  override fun toString(): String =
    "[SR2Controller 0x${
      Integer.toUnsignedString(
        this.hashCode(),
        16,
      )
    } \"${this.publication.metadata.title}\"]"
}
