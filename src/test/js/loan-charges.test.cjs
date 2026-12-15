const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {JSDOM} = require('jsdom');

test('charge preview shows server amounts and clears stale fees', () => {
  const dom = new JSDOM('<form><section data-charge-preview data-top-up-charges="true"><div data-charge-kind="PROCESSING"><output data-charge-display></output></div><p data-top-up-no-fees hidden></p><p data-charge-error hidden></p></section></form>', {runScripts:'outside-only'});
  const w = dom.window, form = w.document.querySelector('form');
  w.eval(fs.readFileSync('src/main/resources/static/js/loan-charges.js', 'utf8'));
  const quote = terms => form.dispatchEvent(new w.CustomEvent('loan:quote', {detail:{charges:{terms}}}));
  quote([{code:'PROCESSING', amount:'7.50', percentage:'0.75'}]);
  assert.equal(form.querySelector('output').textContent, '7.50 (0.75%)');
  assert.equal(form.querySelector('[data-charge-kind]').hidden, false);
  assert.equal(form.querySelectorAll('input').length, 0);
  quote([]);
  assert.equal(form.querySelector('[data-top-up-no-fees]').hidden, false);
  form.dispatchEvent(new w.Event('loan:quote-reset'));
  assert.equal(form.querySelector('output').textContent, '');
  assert.equal(form.querySelector('[data-top-up-no-fees]').hidden, true);
  dom.window.close();
});
