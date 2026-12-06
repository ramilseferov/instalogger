import React from 'react';
import { EventVisualSpec, TONE_CLASSES } from '../../utils/eventVisuals';

interface EventIconBadgeProps {
  spec: EventVisualSpec;
  highlighted?: boolean;
  size?: 'sm' | 'md';
  className?: string;
}

export const EventIconBadge: React.FC<EventIconBadgeProps> = ({
  spec,
  highlighted = true,
  size = 'md',
  className = '',
}) => {
  const tone = TONE_CLASSES[spec.tone];
  const Icon = spec.icon;
  const PipIcon = spec.pipIcon;

  const boxSize = size === 'sm' ? 'w-8 h-8 rounded-lg' : 'w-10 h-10 rounded-xl';
  const iconSize = size === 'sm' ? 15 : 17;

  return (
    <div
      className={`relative shrink-0 border flex items-center justify-center transition-colors duration-150 ${boxSize} ${
        highlighted ? tone.iconBox : tone.iconBoxMuted
      } ${className}`}
    >
      <Icon
        size={iconSize}
        strokeWidth={1.6}
        className={highlighted ? tone.iconColor : `${tone.iconColor} opacity-80`}
      />
      {PipIcon && (
        <span
          className={`absolute -bottom-1 -right-1 w-4 h-4 rounded-full flex items-center justify-center ring-2 ring-[var(--bg-surface)] ${tone.pip}`}
        >
          <PipIcon size={9} strokeWidth={2.4} />
        </span>
      )}
    </div>
  );
};
