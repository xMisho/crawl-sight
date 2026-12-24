// WebKit needs an explicit tab stop for keyboard scrolling. Skip cells that fit.
export function focusOverflow(element: HTMLElement | null) {
  if (!element) return;
  const update = () => {
    if (element.scrollHeight > element.clientHeight || element.scrollWidth > element.clientWidth) {
      element.tabIndex = 0;
    } else {
      element.removeAttribute('tabindex');
    }
  };
  // WebKit can focus a generic scroll container without scrolling it on arrows.
  const scroll = (event: KeyboardEvent) => {
    if (event.target !== element || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    const { scrollTop, scrollLeft } = element;
    switch (event.key) {
      case 'ArrowDown':
        element.scrollTop += 40;
        break;
      case 'ArrowUp':
        element.scrollTop -= 40;
        break;
      case 'ArrowRight':
        element.scrollLeft += 40;
        break;
      case 'ArrowLeft':
        element.scrollLeft -= 40;
        break;
      default:
        return;
    }
    // Allow normal page navigation at the ends of the region.
    if (scrollTop !== element.scrollTop || scrollLeft !== element.scrollLeft) event.preventDefault();
  };
  element.addEventListener('keydown', scroll);
  const size = new ResizeObserver(update);
  size.observe(element);
  // Sorting or paging can change the text without changing the capped cell height.
  const content = new MutationObserver(update);
  content.observe(element, { childList: true, characterData: true, subtree: true });
  return () => {
    element.removeEventListener('keydown', scroll);
    size.disconnect();
    content.disconnect();
  };
}
