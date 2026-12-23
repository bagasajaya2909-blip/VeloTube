import React, { useCallback, useRef, useState } from 'react';
import { RefreshCw } from 'lucide-react';

interface PullToRefreshProps {
  onRefresh: () => Promise<void> | void;
  disabled?: boolean;
  children: React.ReactNode;
}

const PULL_THRESHOLD = 68;
const MAX_PULL = 104;

function isInteractivePullBlocker(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  return Boolean(
    target.closest('[role="dialog"], video, input, textarea, select, [data-no-ptr="true"]')
  );
}

export const PullToRefresh: React.FC<PullToRefreshProps> = ({
  onRefresh,
  disabled = false,
  children,
}) => {
  const [pullDistance, setPullDistance] = useState(0);
  const [refreshing, setRefreshing] = useState(false);

  const startYRef = useRef<number | null>(null);
  const startXRef = useRef<number | null>(null);
  const pullingRef = useRef(false);
  const pullDistanceRef = useRef(0);
  pullDistanceRef.current = pullDistance;

  const resetPull = useCallback(() => {
    startYRef.current = null;
    startXRef.current = null;
    pullingRef.current = false;
    setPullDistance(0);
  }, []);

  const handleTouchStart = useCallback(
    (e: React.TouchEvent<HTMLDivElement>) => {
      if (disabled || refreshing || e.touches.length !== 1) return;
      if (window.scrollY > 2) return;
      if (isInteractivePullBlocker(e.target)) return;

      startYRef.current = e.touches[0].clientY;
      startXRef.current = e.touches[0].clientX;
      pullingRef.current = false;
    },
    [disabled, refreshing]
  );

  const handleTouchMove = useCallback(
    (e: React.TouchEvent<HTMLDivElement>) => {
      if (disabled || refreshing || startYRef.current === null || startXRef.current === null) {
        return;
      }
      if (window.scrollY > 2 && !pullingRef.current) {
        startYRef.current = null;
        startXRef.current = null;
        return;
      }

      const touch = e.touches[0];
      const dy = touch.clientY - startYRef.current;
      const dx = Math.abs(touch.clientX - startXRef.current);

      if (!pullingRef.current) {
        if (dy < 8) return;
        if (dx > dy * 0.8) {
          startYRef.current = null;
          startXRef.current = null;
          return;
        }
        pullingRef.current = true;
      }

      if (dy <= 0) {
        setPullDistance(0);
        return;
      }

      // Rubber-band damping for smooth native feel
      const damped = Math.min(MAX_PULL, Math.round(dy * 0.48));
      setPullDistance(damped);
    },
    [disabled, refreshing]
  );

  const handleTouchEnd = useCallback(async () => {
    if (!pullingRef.current || refreshing) {
      resetPull();
      return;
    }

    const finalDistance = pullDistanceRef.current;
    startYRef.current = null;
    startXRef.current = null;
    pullingRef.current = false;

    if (finalDistance >= PULL_THRESHOLD) {
      setRefreshing(true);
      setPullDistance(52);
      try {
        await onRefresh();
      } finally {
        setRefreshing(false);
        setPullDistance(0);
      }
    } else {
      setPullDistance(0);
    }
  }, [onRefresh, refreshing, resetPull]);

  const progress = Math.min(1, pullDistance / PULL_THRESHOLD);
  const readyToRefresh = pullDistance >= PULL_THRESHOLD;
  const visible = pullDistance > 6 || refreshing;

  return (
    <div
      onTouchStart={handleTouchStart}
      onTouchMove={handleTouchMove}
      onTouchEnd={() => void handleTouchEnd()}
      onTouchCancel={resetPull}
      className="relative flex-1 min-w-0"
    >
      {/* Floating Pull-to-Refresh Indicator */}
      <div
        aria-live="polite"
        className="pointer-events-none flex justify-center overflow-hidden transition-[height,opacity] duration-150"
        style={{
          height: visible ? `${Math.max(refreshing ? 52 : 0, pullDistance)}px` : '0px',
          opacity: visible ? Math.max(0.25, progress) : 0,
        }}
      >
        <div className="my-auto inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full bg-[#18181C] border border-[#26262C] shadow-lg text-xs font-medium text-[#F4F4F5]">
          <RefreshCw
            className={`w-3.5 h-3.5 text-[var(--primary)] ${refreshing ? 'animate-spin' : ''}`}
            style={
              refreshing
                ? undefined
                : { transform: `rotate(${Math.round(progress * 270)}deg)` }
            }
          />
          <span>
            {refreshing
              ? 'Memuat ulang...'
              : readyToRefresh
                ? 'Lepas untuk muat ulang'
                : 'Tarik untuk muat ulang'}
          </span>
        </div>
      </div>

      {children}
    </div>
  );
};
