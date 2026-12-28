// The pages work without this file, except for sending cards to the printer.
for (const button of document.querySelectorAll('[data-step]')) {
  button.addEventListener('click', () => {
    const input = button.parentElement.querySelector('input');
    Number(button.dataset.step) > 0 ? input.stepUp() : input.stepDown();
  });
}

const printer = document.querySelector('iframe.printer');
if (printer) {
  // Reloading the page must not print the cards again.
  const address = new URL(location.href);
  address.searchParams.delete('print');
  history.replaceState(null, '', address);
  const print = () => { printer.contentWindow.focus(); printer.contentWindow.print(); };
  if (printer.contentDocument?.readyState === 'complete' && printer.contentDocument.body?.classList.contains('sheet')) print();
  else printer.addEventListener('load', print, { once: true });
}

// A page that refreshes itself must not take away what is being typed.
const refresh = document.querySelector('meta[http-equiv=refresh]');
if (refresh) {
  const seconds = Number(refresh.content);
  refresh.remove();
  setInterval(() => { if (!document.activeElement?.matches('input')) location.reload(); }, seconds * 1000);
}
