package org.librarysimplified.r2.api

import org.readium.r2.shared.publication.Href
import org.readium.r2.shared.publication.services.search.SearchIterator

/**
 * The type of events published by R2 controllers.
 */

sealed class SR2Event {
  /**
   * The subset of events that correspond to errors.
   */

  sealed class SR2Error : SR2Event() {
    /**
     * An attempt was made to open a chapter in a book that does not exist.
     */

    data class SR2ChapterNonexistent(
      val chapterHref: String,
      val message: String,
    ) : SR2Error()

    /**
     * An attempt was made to execute a command that requires access to a [WebView],
     * but not web view is currently connected to the controller.
     */

    data class SR2WebViewInaccessible(
      val message: String,
    ) : SR2Error()
  }

  /**
   * The center of the webview was tapped. Implementors may want to show reader
   * controls as a result of this event. For convenience, the controller tracks
   * a boolean value indicating whether or not the UI should be shown, assuming
   * that the UI starts initially visible and the visibility is toggled on each
   * center tap.
   */

  @Deprecated("No longer published by the reader.")
  class SR2OnCenterTapped(
    val uiVisible: Boolean,
  ) : SR2Event()

  /**
   * The reading position changed.
   */

  data class SR2ReadingPositionChanged(
    val chapterHref: Href,
    val chapterProgress: Double,
    val chapterTitle: String?,
    val currentPage: Int?,
    val pageCount: Int?,
    val bookProgress: Double?,
    val estimatedBookPageCurrent: Int? = null,
    val estimatedBookPageTotal: Int? = null,
  ) : SR2Event() {
    init {
      require(this.chapterProgress in 0.0..1.0) {
        "Chapter progress ${this.chapterProgress} must be in the range [0, 1]"
      }
      require(this.bookProgress == null || this.bookProgress in 0.0..1.0) {
        "Book progress ${this.bookProgress} must be null or in the range [0, 1]"
      }
    }

    val bookProgressPercent: Int?
      get() = this.bookProgress?.let { (it * 100.0).toInt() }

    val locator =
      SR2Locator.SR2LocatorPercent.create(this.chapterHref, this.chapterProgress)
  }

  /**
   * The set of events related to bookmarks.
   */

  sealed class SR2BookmarkEvent : SR2Event() {
    /**
     * A bookmark was created in the reader. The observer of this event should save the bookmark
     * into persistent storage.
     */
    data class SR2BookmarkCreated(
      val bookmark: SR2Bookmark,
    ) : SR2BookmarkEvent()

    /**
     * A bookmark was deleted in the reader. The observer of this event should delete the bookmark
     * from persistent storage.
     */
    data class SR2BookmarkDeleted(
      val bookmark: SR2Bookmark,
    ) : SR2BookmarkEvent()
  }

  /**
   * The user attempted to open a link that should be opened in an external web browser.
   */

  data class SR2ExternalLinkSelected(
    val link: String,
  ) : SR2Event()

  /**
   * The user tapped an image in the reader. The image URL is the absolute URL of the image resource.
   */

  data class SR2ImageTapped(
    val imageUrl: String,
  ) : SR2Event()

  /**
   * The reader theme was changed.
   */

  data class SR2ThemeChanged(
    val theme: SR2Theme,
  ) : SR2Event()

  /**
   * The page set is currently being recalculated. The progress value is in the range [0, 1].
   */

  data class SR2PageSetRecalculating(
    val progress: Double,
  ) : SR2Event() {
    init {
      require(progress in 0.0..1.0) {
        "Page set recalculation progress $progress must be in the range [0, 1]"
      }
    }
  }

  /**
   * The page set has finished recalculating.
   */

  class SR2PageSetRecalculationFinished : SR2Event()

  /**
   * The set of events related to commands.
   */

  sealed class SR2CommandEvent : SR2Event() {
    /**
     * The command to which the event refers.
     */

    abstract val command: SR2Command

    /**
     * The execution of a command started.
     */

    data class SR2CommandExecutionStarted(
      override val command: SR2Command,
    ) : SR2CommandEvent()

    /**
     * A command is executing and is expected to take long enough that the user should probably
     * be shown a progress bar.
     */

    data class SR2CommandExecutionRunningLong(
      override val command: SR2Command,
    ) : SR2CommandEvent()

    /**
     * The searching command is finished and returns a search iterator containing the results
     */

    data class SR2CommandSearchResults constructor(
      override val command: SR2Command,
      val searchIterator: SearchIterator?,
    ) : SR2CommandEventCompleted()

    /**
     * The execution of a command finished.
     */

    sealed class SR2CommandEventCompleted : SR2CommandEvent() {
      /**
       * The execution of a command succeeded.
       */

      data class SR2CommandExecutionSucceeded(
        override val command: SR2Command,
      ) : SR2CommandEventCompleted()

      /**
       * The execution of a command failed.
       */

      data class SR2CommandExecutionFailed(
        override val command: SR2Command,
        val exception: Exception,
      ) : SR2CommandEventCompleted()
    }
  }
}
