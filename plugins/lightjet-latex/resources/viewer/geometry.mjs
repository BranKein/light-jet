export function clientPointToPdf(clientX, clientY, rect, viewport) {
  const [x, y] = viewport.convertToPdfPoint(
    (clientX - rect.left) * viewport.width / rect.width,
    (clientY - rect.top) * viewport.height / rect.height,
  );
  const [left, , , top] = viewport.viewBox;
  return { x: (x - left) * viewport.userUnit, y: (top - y) * viewport.userUnit };
}

export function pdfPointToClient(x, y, rect, viewport) {
  const [left, , , top] = viewport.viewBox;
  const [pageX, pageY] = viewport.convertToViewportPoint(left + x / viewport.userUnit, top - y / viewport.userUnit);
  return {
    x: rect.left + pageX * rect.width / viewport.width,
    y: rect.top + pageY * rect.height / viewport.height,
  };
}

export function pdfBoxToPage(x, y, width, height, viewport) {
  const rect = { left: 0, top: 0, width: viewport.width, height: viewport.height };
  const start = pdfPointToClient(x, y, rect, viewport);
  const end = pdfPointToClient(x + width, y + height, rect, viewport);
  return {
    left: Math.min(start.x, end.x),
    top: Math.min(start.y, end.y),
    width: Math.abs(end.x - start.x),
    height: Math.abs(end.y - start.y),
  };
}

export function fitWidthScale(availableWidth, pageWidth) {
  return Math.max(1, availableWidth) / pageWidth;
}

export function fitPageScale(availableWidth, availableHeight, pageWidth, pageHeight) {
  return Math.min(fitWidthScale(availableWidth, pageWidth), Math.max(1, availableHeight) / pageHeight);
}

function firstPageEndingAfter(pages, offset) {
  let start = 0;
  let end = pages.length;
  while (start < end) {
    const middle = Math.floor((start + end) / 2);
    const { top, height } = pages[middle];
    if (top + height <= offset) {
      start = middle + 1;
    }
    else {
      end = middle;
    }
  }
  return start;
}

export function capturePosition(pages, scrollTop, scale) {
  const index = Math.min(firstPageEndingAfter(pages, scrollTop), pages.length - 1);
  const page = pages[index];
  const fraction = Math.min(1, Math.max(0, (scrollTop - page.top) / page.height));
  return { index, fraction, scale, atStart: scrollTop === 0 };
}

export function restorePosition(pages, position, maxScrollTop) {
  if (position.atStart) return 0;
  const page = pages[Math.min(position.index, pages.length - 1)];
  return Math.min(maxScrollTop, page.top + page.height * position.fraction);
}

// The page with the largest visible height; the first one wins a tie, so a page scrolled to the top is current.
export function currentPageIndex(pages, scrollTop, height) {
  const { start, end } = visibleRange(pages, scrollTop, height);
  let best = Math.min(start, pages.length - 1);
  let bestHeight = -Infinity;
  for (let index = start; index < end; index++) {
    const { top, height: pageHeight } = pages[index];
    const shown = Math.min(top + pageHeight, scrollTop + height) - Math.max(top, scrollTop);
    if (shown > bestHeight + 0.5) {
      best = index;
      bestHeight = shown;
    }
  }
  return best;
}

export function visibleRange(pages, scrollTop, height) {
  const start = firstPageEndingAfter(pages, scrollTop);
  let end = start;
  while (end < pages.length && pages[end].top < scrollTop + height) {
    end++;
  }
  return { start, end };
}

export function renderRange({ start, end }, pageCount) {
  return { start: Math.max(0, start - 1), end: Math.min(pageCount, end + 1) };
}

export function canvasDimensions(width, height, devicePixelRatio, maxPixels, maxSide) {
  const scale = Math.min(devicePixelRatio, Math.sqrt(maxPixels / (width * height)), maxSide / width, maxSide / height);
  const pixelWidth = Math.min(maxPixels, Math.max(1, Math.floor(width * scale)));
  const pixelHeight = Math.max(1, Math.floor(height * scale));
  return { width: pixelWidth, height: Math.min(pixelHeight, Math.floor(maxPixels / pixelWidth)) };
}
