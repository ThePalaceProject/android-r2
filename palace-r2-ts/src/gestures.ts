import { requireDefined } from './notnull';

/**
 * The API exposed by the gesture handler.
 */

export interface SR2GesturesType {
  /**
   * A starting touch event was received.
   */

  onTouchStart(event: TouchEvent): void;

  /**
   * An ending touch event was received.
   */

  onTouchEnd(event: TouchEvent): void;

  /**
   * A starting mouse event was received.
   */

  onMouseDown(event: MouseEvent): void;

  /**
   * An ending mouse event was received.
   */

  onMouseUp(event: MouseEvent): void;
}

export interface SR2GestureParametersType {
  window: Window;
  onTapLeft: () => void;
  onTapRight: () => void;
  onSwipeLeft: () => void;
  onSwipeRight: () => void;
  onImageTap?: (imageSrc: string) => void;
}

export class SR2Gestures implements SR2GesturesType {
  private readonly availWidth: number;
  private readonly availHeight: number;
  private startX = 0;
  private startY = 0;
  private timeStart: number = Date.now();
  private singleTouch = false;
  private readonly onTapLeft: () => void;
  private readonly onTapRight: () => void;
  private readonly onSwipeLeft: () => void;
  private readonly onSwipeRight: () => void;
  private readonly onImageTap: ((imageSrc: string) => void) | undefined;
  private imageTarget: Element | null = null;

  private constructor(
    availWidth: number,
    availHeight: number,
    parameters: SR2GestureParametersType,
  ) {
    this.availWidth = requireDefined(availWidth, 'AvailWidth');
    this.availHeight = requireDefined(availHeight, 'AvailHeight');
    this.onTapLeft = requireDefined(parameters.onTapLeft, 'OnTapLeft');
    this.onTapRight = requireDefined(parameters.onTapRight, 'OnTapRight');
    this.onSwipeLeft = requireDefined(parameters.onSwipeLeft, 'OnSwipeLeft');
    this.onSwipeRight = requireDefined(parameters.onSwipeRight, 'OnSwipeRight');
    this.onImageTap = parameters.onImageTap;
  }

  onTouchStart(event: TouchEvent): void {
    this.timeStart = Date.now();
    this.imageTarget = null;

    const target: EventTarget | null = event.target;
    if (target instanceof Element) {
      const tagName = target.nodeName.toUpperCase();
      if (tagName === 'A') {
        this.singleTouch = false;
        return;
      }
      if (
        this.onImageTap !== undefined &&
        (tagName === 'IMG' || tagName === 'SVG')
      ) {
        this.imageTarget = target;
      }
    }

    this.singleTouch = event.touches.length === 1;
    const touch: Touch | undefined = event.changedTouches[0];
    if (!touch) {
      return;
    }

    this.startX = touch.screenX % this.availWidth;
    this.startY = touch.screenY % this.availHeight;
  }

  private imageSrc(element: Element): string | null {
    const src = (element as { src?: unknown }).src;
    if (typeof src === 'string' && src.length > 0) {
      return src;
    }
    return null;
  }

  onTouchEnd(event: TouchEvent): void {
    const timeEnd = Date.now();
    const timeDelta = timeEnd - this.timeStart;

    if (!this.singleTouch) {
      return;
    }

    const touch = event.changedTouches[0];
    if (!touch) {
      return;
    }

    const relativeDistanceX = Math.abs(
      ((touch.screenX % this.availWidth) - this.startX) / this.availWidth,
    );
    const relativeDistanceY = Math.abs(
      ((touch.screenY % this.availHeight) - this.startY) / this.availHeight,
    );
    const touchDistance = Math.max(relativeDistanceX, relativeDistanceY);

    const swipeFarEnough = relativeDistanceX > 0.25;
    const swipeFastEnough = timeDelta < 250;
    if (swipeFastEnough && swipeFarEnough) {
      this.imageTarget = null;
      this.onSwipe(event);
      return;
    }

    const tapAreaSize = 0.01;
    if (touchDistance < tapAreaSize) {
      if (this.imageTarget !== null) {
        const src = this.imageSrc(this.imageTarget);
        this.imageTarget = null;
        if (src !== null && this.onImageTap !== undefined) {
          this.onImageTap(src);
        }
        event.stopPropagation();
        event.preventDefault();
        return;
      }
      this.onPageMovementTap(event, touch);
      return;
    }

    this.imageTarget = null;
  }

  onMouseDown(event: MouseEvent): void {
    this.timeStart = Date.now();
    this.imageTarget = null;

    const target: EventTarget | null = event.target;
    if (target instanceof Element) {
      const tagName = target.nodeName.toUpperCase();
      if (tagName === 'A') {
        return;
      }
      if (
        this.onImageTap !== undefined &&
        (tagName === 'IMG' || tagName === 'SVG')
      ) {
        this.imageTarget = target;
      }
    }

    this.startX = event.screenX % this.availWidth;
    this.startY = event.screenY % this.availHeight;
  }

  onMouseUp(event: MouseEvent): void {
    const relativeDistanceX = Math.abs(
      ((event.screenX % this.availWidth) - this.startX) / this.availWidth,
    );
    const relativeDistanceY = Math.abs(
      ((event.screenY % this.availHeight) - this.startY) / this.availHeight,
    );
    const mouseDistance = Math.max(relativeDistanceX, relativeDistanceY);

    const tapAreaSize = 0.01;
    if (mouseDistance < tapAreaSize) {
      if (this.imageTarget !== null) {
        const src = this.imageSrc(this.imageTarget);
        this.imageTarget = null;
        if (src !== null && this.onImageTap !== undefined) {
          this.onImageTap(src);
        }
        event.stopPropagation();
        event.preventDefault();
        return;
      }
      this.onMousePageMovementTap(event);
      return;
    }

    this.imageTarget = null;
    // If the mouse moved (drag), do nothing — let the WebView handle
    // text selection, copy/paste, etc. normally.
  }

  private onPageMovementTap(event: TouchEvent, touch: Touch) {
    const position = (touch.screenX % this.availWidth) / this.availWidth;

    if (position <= 0.2) {
      this.onTapLeft();
    } else if (position >= 0.8) {
      this.onTapRight();
    }

    event.stopPropagation();
    event.preventDefault();
  }

  private onSwipe(event: TouchEvent) {
    const touch = event.changedTouches[0];

    if (!touch) {
      return;
    }

    const direction =
      ((touch.screenX % this.availWidth) - this.startX) / this.availWidth;

    if (direction > 0) {
      this.onSwipeRight();
    } else {
      this.onSwipeLeft();
    }

    event.stopPropagation();
    event.preventDefault();
  }

  private onMousePageMovementTap(event: MouseEvent) {
    const position = (event.screenX % this.availWidth) / this.availWidth;

    if (position <= 0.2) {
      this.onTapLeft();
    } else if (position >= 0.8) {
      this.onTapRight();
    }

    event.stopPropagation();
    event.preventDefault();
  }

  public static create(parameters: SR2GestureParametersType): SR2GesturesType {
    const availWidth = window.screen.availWidth;
    const availHeight = window.screen.availHeight;

    return new SR2Gestures(availWidth, availHeight, parameters);
  }
}
