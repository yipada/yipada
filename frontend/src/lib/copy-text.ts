/**
 * Copies text to the clipboard, and returns whether that worked.
 *
 * Browsers only have navigator.clipboard on https and localhost. Self-hosted servers may run on plain http,
 * so there is a fallback that works everywhere.
 */
export async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    return copySelection(text);
  }
}

/** Selects the text in a hidden element instead of an input, because a dialog would take the focus back from an input. */
function copySelection(text: string): boolean {
  const selection = document.getSelection();
  if (!selection) return false;

  const element = document.createElement('span');
  element.textContent = text;
  element.setAttribute('aria-hidden', 'true');
  element.style.cssText = 'position:fixed;top:0;opacity:0;white-space:pre;user-select:text;-webkit-user-select:text';
  document.body.append(element);
  selection.selectAllChildren(element);

  // Sets the text itself, so that it's copied without any formatting
  let copied = false;
  const onCopy = (event: ClipboardEvent) => {
    if (!event.clipboardData) return;
    event.preventDefault();
    event.stopPropagation();
    event.clipboardData.setData('text/plain', text);
    copied = true;
  };
  document.addEventListener('copy', onCopy, true);
  try {
    // eslint-disable-next-line @typescript-eslint/no-deprecated -- the only way to copy on plain http
    return document.execCommand('copy') && copied;
  } catch {
    return false;
  } finally {
    document.removeEventListener('copy', onCopy, true);
    selection.removeAllRanges();
    element.remove();
  }
}
