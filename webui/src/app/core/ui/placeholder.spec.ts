import { placeholderGradient } from './placeholder';

describe('placeholderGradient', () => {
  it('the same gradient for the same id, for numbers and texts', () => {
    expect(placeholderGradient(7)).toBe(placeholderGradient(7));
    expect(placeholderGradient('abc')).toBe(placeholderGradient('abc'));
    expect(placeholderGradient(-3)).toMatch(/^linear-gradient/);
  });
});
