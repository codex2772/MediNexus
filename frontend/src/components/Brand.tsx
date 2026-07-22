/*
 * Clinova wordmark. The mark is a small square carrying a stylized pulse/plus — a healthcare cue done as
 * a precise geometric glyph rather than a literal red cross, matching the instrument-not-poster tone.
 */
export function Brand({ size = 20 }: { size?: number }) {
  const box = Math.round(size * 1.15);
  return (
    <span
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        gap: '0.5rem',
        fontWeight: 600,
        fontSize: size,
        letterSpacing: '-0.01em',
        color: 'var(--ink)',
      }}
    >
      <svg width={box} height={box} viewBox="0 0 24 24" aria-hidden="true" style={{ flexShrink: 0 }}>
        <rect x="0.5" y="0.5" width="23" height="23" rx="6" fill="var(--teal)" />
        {/* pulse line with a plus tick — the clinical signal */}
        <path
          d="M4 13 H8 L10 8 L13 17 L15 13 H20"
          fill="none"
          stroke="var(--on-teal)"
          strokeWidth="1.9"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
      <span>
        Clin<span style={{ color: 'var(--teal)' }}>o</span>va
      </span>
    </span>
  );
}
