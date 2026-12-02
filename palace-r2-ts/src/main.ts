console.log('SR2 initializing.');

import { SR2APIType } from './api';
import { SR2Gestures } from './gestures';
import { SR2EPUBLayout } from './layout';
import { mathMakeAccessible } from './math';
import { requireDefined } from './notnull';
import { SR2Page, SR2PageSet } from './pageset';
import { highlightSearchingTerms } from './search_highlight';
import { putSettings, SR2SettingsType } from './settings';
import { unreachable } from './unreachable';
import { smoothScrollTo } from './smooth';

const pageSet = SR2PageSet.create(epubLayout);
let pageCurrent: SR2Page = requireDefined(pageSet.pages()[0], 'InitialPage');

/*
 * A position requested via `goToPosition` before the page set has finished
 * computing pages. `findClosestPage` is only meaningful once the page set is
 * `Ready`; before that it would resolve against the initial placeholder page
 * (a single page at offset 0) and scroll to the top of the chapter. The most
 * recent pending position is applied when the page set transitions to `Ready`.
 */

let pendingPositionOffset: number | null = null;

/** Set the current page. */

function setPage(page: SR2Page) {
  requireDefined(page, 'Page');
  console.log(`Setting current page to: ${JSON.stringify(page)}`);
  pageCurrent = page;
}

/*
 * Tell the native application about the status of the page set. This allows
 * the application to show a progress bar whilst the pages are being calculated.
 */

pageSet.status.subscribe((_, statusNew) => {
  const kind = statusNew.kind;
  switch (kind) {
    case 'Initial': {
      Android.onPageSetInitial();
      break;
    }
    case 'Ready': {
      Android.onPageSetReady(pageSet.pageCount());

      if (pendingPositionOffset !== null) {
        const offset = pendingPositionOffset;
        pendingPositionOffset = null;
        onScrollToPosition(pageSet.findClosestPage(offset), false);
      }

      break;
    }
    case 'CalculatingPages': {
      Android.onPageSetCalculating(statusNew.progress);
      break;
    }
    default: {
      unreachable(kind);
    }
  }
});

function isRTL() {
  return document.body.dir.toLowerCase() === 'rtl';
}

/**
 * The main function that scrolls to a page. This must be the one and only
 * function that writes to the document's scroll element, for the sake of
 * maintainability.
 */

function onScrollToPosition(page: SR2Page, animate: boolean) {
  requireDefined(page, 'Page');

  const scrollElement = document.scrollingElement;
  if (scrollElement === null) {
    console.warn('Document scroll element is null');
    return;
  }

  const factor = isRTL() ? -1 : 1;
  const target = page.scrollOffsetRaw * factor;
  if (animate) {
    smoothScrollTo(scrollElement, target, 100);
  } else {
    scrollElement.scrollLeft = target;
  }

  setPage(page);

  Android.onReadingPositionChanged(
    page.scrollOffset,
    page.index + 1,
    pageSet.pageCount(),
  );
}

function onWantPagePrevious() {
  const page: SR2Page | null = pageSet.pagePrevious(pageCurrent);
  if (page === null) {
    Android.onWantChapterPrevious();
  } else {
    onScrollToPosition(page, true);
  }
}

function onWantPageNext() {
  const page: SR2Page | null = pageSet.pageNext(pageCurrent);
  if (page === null) {
    Android.onWantChapterNext();
  } else {
    onScrollToPosition(page, true);
  }
}

const gestures = SR2Gestures.create({
  window: window,
  onSwipeLeft: () => {
    onWantPageNext();
  },
  onSwipeRight: () => {
    onWantPagePrevious();
  },
  onTapLeft: () => {
    onWantPagePrevious();
  },
  onTapRight: () => {
    onWantPageNext();
  },
  /*
   * The image viewer is only meaningful for reflowable content; the fixed-layout
   * reader handles page turning itself and already supports pinch-to-zoom. Do not
   * emit image-tap events for fixed layouts.
   */
  ...(epubLayout === SR2EPUBLayout.SR2_REFLOWABLE
    ? {
        onImageTap: (imageSrc: string) => {
          Android.onImageTapped(imageSrc);
        },
      }
    : {}),
});

let onViewportWidthChangedExecuting = false;

function onViewportWidthChanged(): void {
  if (onViewportWidthChangedExecuting) {
    return;
  }

  try {
    onViewportWidthChangedExecuting = true;
    console.log('onViewportWidthChanged');

    const scrollingElement = document.scrollingElement;
    if (scrollingElement === null) {
      throw Error('Document scrolling element is null!');
    }

    const documentWidth = scrollingElement.scrollWidth;
    // We can't rely on window.innerWidth for the pageWidth on Android, because if the
    // device pixel ratio is not an integer, we get rounding issues offsetting the pages.
    //
    // See https://github.com/readium/readium-css/issues/97
    // and https://github.com/readium/r2-navigator-kotlin/issues/146
    const width = Android.onGetViewportWidth();
    const pageWidth = width / window.devicePixelRatio;

    const root = document.documentElement;
    root.style.setProperty(
      '--RS__viewportWidth',
      `calc(${width.toString()}px / ${window.devicePixelRatio.toString()})`,
    );

    pageSet.recompute(documentWidth, pageWidth);
  } finally {
    onViewportWidthChangedExecuting = false;
  }
}

function onPutSettings(settings: SR2SettingsType) {
  putSettings(settings);
  // Defer recomputation to the next animation frame so that the browser has
  // reflowed with the new CSS properties (font-size, font-family, etc.) before
  // we read scrollingElement.scrollWidth.
  requestAnimationFrame(onViewportWidthChanged);
}

function onHighlightSearchingTerms(
  searchingTerms: string,
  clearHighlight: boolean,
) {
  highlightSearchingTerms(searchingTerms, clearHighlight);
}

function onScrollToID(id: string) {
  const element = document.getElementById(id);
  if (!element) {
    console.warn(`No element with id ${id}`);
    return;
  }
  console.log(`Scrolling to element ${element.localName} with ID ${id}`);
  const scrollElement = document.scrollingElement;
  if (scrollElement === null) {
    console.warn('Document scroll element is null');
    return;
  }
  // Measure the element's position in the document in the same raw-pixel
  // coordinates the page set is computed in. getBoundingClientRect() returns
  // the element's position relative to the viewport, so we add the viewport's
  // own offset within the document (chosen to match how onScrollToPosition
  // assigns scrollLeft, including the RTL sign flip).
  const rect = element.getBoundingClientRect();

  let factor: number;
  if (isRTL()) {
    factor = -1;
  } else {
    factor = 1;
  }

  const elementOffset = rect.left + factor * scrollElement.scrollLeft;

  const documentWidth = scrollElement.scrollWidth;
  const clientWidth = scrollElement.clientWidth;
  let maxOffset = documentWidth - clientWidth;
  if (maxOffset < 0) {
    maxOffset = 0;
  }

  let normalized: number;
  if (maxOffset <= 0) {
    normalized = 0.0;
  } else {
    const quotient = elementOffset / maxOffset;
    if (quotient < 0.0) {
      normalized = 0.0;
    } else if (quotient > 1.0) {
      normalized = 1.0;
    } else {
      normalized = quotient;
    }
  }

  onScrollToPosition(pageSet.findClosestPage(normalized), false);
}

/**
 * The API exposed to the native application.
 */

export const api: SR2APIType = {
  highlightSearchingTerms: function (
    searchingTerms: string,
    clearHighlight: boolean,
  ): void {
    onHighlightSearchingTerms(searchingTerms, clearHighlight);
  },
  turnPageLeft: function () {
    onWantPagePrevious();
  },
  turnPageRight: function () {
    onWantPageNext();
  },
  goToPosition: function (offset: number): void {
    if (pageSet.statusNow().kind === 'Ready') {
      onScrollToPosition(pageSet.findClosestPage(offset), false);
    } else {
      pendingPositionOffset = offset;
    }
  },
  goToId: function (id: string): void {
    onScrollToID(id);
  },
  putSettings: function (settings: SR2SettingsType): void {
    onPutSettings(settings);
  },
};

/*
 * Expose the API in a manner that will survive minification.
 */

declare global {
  interface Window {
    api: SR2APIType;
  }
}

window.api = api;

/*
 * Register an event listener so that the Android app can receive the error messages.
 */

window.addEventListener(
  'error',
  function (event) {
    Android.onLogError(event.message, event.filename, event.lineno);
  },
  false,
);

/*
 * Respond to orientation changes and other events once the page has loaded.
 */

window.addEventListener(
  'load',
  function () {
    mathMakeAccessible().catch((error: unknown) => {
      console.warn(`SR2 math: ${String(error)}`);
    });

    // Observe changes to the root element's dimensions. This catches orientation
    // changes, font loading, and any other layout-shift that alters the viewport,
    // without needing separate handlers for each cause.
    const resizeObserver = new ResizeObserver(() => {
      onViewportWidthChanged();
    });
    resizeObserver.observe(document.documentElement);

    window.document.addEventListener('touchstart', (event) => {
      gestures.onTouchStart(event);
    });

    window.document.addEventListener('touchend', (event) => {
      gestures.onTouchEnd(event);
    });

    window.document.addEventListener('mousedown', (event) => {
      gestures.onMouseDown(event);
    });

    window.document.addEventListener('mouseup', (event) => {
      gestures.onMouseUp(event);
    });
  },
  false,
);

console.log('SR2 initialized.');
