import test from 'node:test';
import assert from 'node:assert/strict';
import { normalizeVector, cosineScore, chooseSuggestions, CAT_PROMPTS, LOCAL_MODEL_INFO } from '../../src/local-ai.shared';

const unit = (axis: number) => Array.from({ length: 512 }, (_, index) => index === axis ? 1 : 0);
test('local embedding normalization preserves cosine ordering and rejects malformed model output', () => {
  const a = normalizeVector(unit(0).map(value => value * 3));
  assert.equal(cosineScore(a, unit(0)), 1);
  assert.equal(cosineScore(a, unit(1)), 0);
  assert.equal(cosineScore(a, a.map(value => -value)), -1);
  assert.throws(() => normalizeVector([1, 2]));
  assert.throws(() => normalizeVector(new Array(512).fill(0)));
  assert.throws(() => normalizeVector([NaN, ...new Array(511).fill(0)]));
});
test('non-cat winning prompt yields no tags; finite candidate suggestions are bounded', () => {
  const image = unit(0);
  const nonCatFirst = CAT_PROMPTS.map(prompt => prompt.tag === null ? image : unit(1));
  assert.deepEqual(chooseSuggestions(image, nonCatFirst), []);
  const catFirst = CAT_PROMPTS.map(prompt => prompt.tag === 'sleepy' ? image : unit(1));
  assert.deepEqual(chooseSuggestions(image, catFirst), ['sleepy']);
  const tiedCats = CAT_PROMPTS.map(prompt => prompt.tag ? image : unit(1));
  assert.equal(chooseSuggestions(image, tiedCats).length, 3);
});
test('published download budget includes pinned q8 weights, tokenizer, and runtime', () => {
  assert.equal(LOCAL_MODEL_INFO.weightsBytes, 24281512);
  assert.equal(LOCAL_MODEL_INFO.downloadBytes, 54840463);
  assert.equal(LOCAL_MODEL_INFO.embeddingDimensions, 512);
});

