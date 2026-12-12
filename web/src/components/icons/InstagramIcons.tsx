import React from 'react';

export interface IGIconProps {
  size?: number;
  filled?: boolean;
  strokeWidth?: number;
  className?: string;
}

const baseProps = (size: number, className?: string) => ({
  width: size,
  height: size,
  viewBox: '0 0 24 24',
  fill: 'none',
  xmlns: 'http://www.w3.org/2000/svg',
  className,
  'aria-hidden': true as const,
});

export const IGHomeIcon: React.FC<IGIconProps> = ({
  size = 20,
  filled = false,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    {filled ? (
      <path
        d="M12 2.5C11.6 2.5 11.22 2.64 10.92 2.89L3.12 9.35C2.73 9.67 2.5 10.15 2.5 10.66V19.8C2.5 20.74 3.26 21.5 4.2 21.5H9.2C9.75 21.5 10.2 21.05 10.2 20.5V15.2C10.2 14.65 10.65 14.2 11.2 14.2H12.8C13.35 14.2 13.8 14.65 13.8 15.2V20.5C13.8 21.05 14.25 21.5 14.8 21.5H19.8C20.74 21.5 21.5 20.74 21.5 19.8V10.66C21.5 10.15 21.27 9.67 20.88 9.35L13.08 2.89C12.78 2.64 12.4 2.5 12 2.5Z"
        fill="currentColor"
      />
    ) : (
      <path
        d="M3.5 10.2L12 3.2L20.5 10.2V19.5C20.5 20.33 19.83 21 19 21H15V14.8C15 14.25 14.55 13.8 14 13.8H10C9.45 13.8 9 14.25 9 14.8V21H5C4.17 21 3.5 20.33 3.5 19.5V10.2Z"
        stroke="currentColor"
        strokeWidth={strokeWidth}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    )}
  </svg>
);

export const IGHeartIcon: React.FC<IGIconProps> = ({
  size = 20,
  filled = false,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    {filled ? (
      <path
        d="M12 21.2C11.72 21.2 11.44 21.12 11.2 20.96C10.55 20.52 2.6 15.1 2.6 8.9C2.6 5.42 5.26 2.9 8.45 2.9C10.12 2.9 11.35 3.66 12 4.72C12.65 3.66 13.88 2.9 15.55 2.9C18.74 2.9 21.4 5.42 21.4 8.9C21.4 15.1 13.45 20.52 12.8 20.96C12.56 21.12 12.28 21.2 12 21.2Z"
        fill="currentColor"
      />
    ) : (
      <path
        d="M12 20.3C12 20.3 3.5 14.8 3.5 8.9C3.5 5.9 5.8 3.8 8.5 3.8C10.2 3.8 11.4 4.7 12 5.9C12.6 4.7 13.8 3.8 15.5 3.8C18.2 3.8 20.5 5.9 20.5 8.9C20.5 14.8 12 20.3 12 20.3Z"
        stroke="currentColor"
        strokeWidth={strokeWidth}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    )}
  </svg>
);

export const IGProfileIcon: React.FC<IGIconProps> = ({
  size = 20,
  filled = false,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    {filled ? (
      <path
        fillRule="evenodd"
        clipRule="evenodd"
        d="M12 2.2C6.59 2.2 2.2 6.59 2.2 12C2.2 17.41 6.59 21.8 12 21.8C17.41 21.8 21.8 17.41 21.8 12C21.8 6.59 17.41 2.2 12 2.2ZM12 6.4C10.23 6.4 8.8 7.83 8.8 9.6C8.8 11.37 10.23 12.8 12 12.8C13.77 12.8 15.2 11.37 15.2 9.6C15.2 7.83 13.77 6.4 12 6.4ZM6.6 18.2C7.8 15.8 9.7 14.8 12 14.8C14.3 14.8 16.2 15.8 17.4 18.2C15.9 19.6 14.05 20.4 12 20.4C9.95 20.4 8.1 19.6 6.6 18.2Z"
        fill="currentColor"
      />
    ) : (
      <>
        <circle cx="12" cy="12" r="9.2" stroke="currentColor" strokeWidth={strokeWidth} />
        <circle cx="12" cy="9.9" r="3.1" stroke="currentColor" strokeWidth={strokeWidth} />
        <path
          d="M6.3 18.7C7.4 16.4 9.5 15.2 12 15.2C14.5 15.2 16.6 16.4 17.7 18.7"
          stroke="currentColor"
          strokeWidth={strokeWidth}
          strokeLinecap="round"
        />
      </>
    )}
  </svg>
);

export const IGMenuIcon: React.FC<IGIconProps> = ({
  size = 20,
  filled = false,
  strokeWidth,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M4 6.5H20M4 12H20M4 17.5H20"
      stroke="currentColor"
      strokeWidth={strokeWidth ?? (filled ? 2.5 : 1.9)}
      strokeLinecap="round"
    />
  </svg>
);

export const IGCreateBoxIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <rect
      x="3.2"
      y="3.2"
      width="17.6"
      height="17.6"
      rx="4.2"
      stroke="currentColor"
      strokeWidth={strokeWidth}
    />
    <path
      d="M12 8V16M8 12H16"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
    />
  </svg>
);

export const IGPostsGridIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.75,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <rect
      x="3.5"
      y="3.5"
      width="17"
      height="17"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinejoin="round"
    />
    <path
      d="M9.17 3.5V20.5M14.83 3.5V20.5M3.5 9.17H20.5M3.5 14.83H20.5"
      stroke="currentColor"
      strokeWidth={strokeWidth}
    />
  </svg>
);

export const IGReelsIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.85,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <rect
      x="3.2"
      y="3.2"
      width="17.6"
      height="17.6"
      rx="4.2"
      stroke="currentColor"
      strokeWidth={strokeWidth}
    />
    <path
      d="M3.4 8.2H20.6M8.5 3.3L10.7 8.2M14.2 3.3L16.4 8.2"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
    />
    <path d="M10.2 11.1L15.6 14.3L10.2 17.5V11.1Z" fill="currentColor" />
  </svg>
);

export const IGRepostsIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M17.5 14.5V8.2C17.5 6.43 16.07 5 14.3 5H7.5M9.8 2.8L7.2 5L9.8 7.2M6.5 9.5V15.8C6.5 17.57 7.93 19 9.7 19H16.5M14.2 16.8L16.8 19L14.2 21.2"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const IGCommentBubbleIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M20.6 20.6L16.1 19.3C14.88 19.95 13.48 20.3 12 20.3C7.25 20.3 3.4 16.58 3.4 12C3.4 7.42 7.25 3.7 12 3.7C16.75 3.7 20.6 7.42 20.6 12C20.6 13.65 20.1 15.18 19.24 16.46L20.6 20.6Z"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const IGSharePlaneIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M21.2 3.6L2.8 10.6L10.1 13.8L13.4 21.1L21.2 3.6ZM21.2 3.6L10.1 13.8"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const IGSaveBookmarkIcon: React.FC<IGIconProps> = ({
  size = 20,
  filled = false,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    {filled ? (
      <path
        d="M5.2 2.8H18.8C19.35 2.8 19.8 3.25 19.8 3.8V20.8C19.8 21.3 19.22 21.6 18.82 21.3L12 16.1L5.18 21.3C4.78 21.6 4.2 21.3 4.2 20.8V3.8C4.2 3.25 4.65 2.8 5.2 2.8Z"
        fill="currentColor"
      />
    ) : (
      <path
        d="M5.5 3.5H18.5V20.6L12 15.6L5.5 20.6V3.5Z"
        stroke="currentColor"
        strokeWidth={strokeWidth}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    )}
  </svg>
);

export const IGCarouselIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 2.0,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <rect x="5.8" y="3.2" width="15" height="15" rx="3" fill="currentColor" />
    <path
      d="M3.2 8.6V17.8C3.2 19.46 4.54 20.8 6.2 20.8H15.4"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const IGArchiveHistoryIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M4.2 12A7.8 7.8 0 1 1 6.4 17.4M4.2 7.6V12H8.5M12 7.8V12.2L15.2 14"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const IGStoriesRingIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.85,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <circle cx="12" cy="12" r="9.2" stroke="currentColor" strokeWidth={strokeWidth} />
    <circle cx="12" cy="12" r="5.8" stroke="currentColor" strokeWidth={strokeWidth} />
    <path d="M10.8 9.6L14.8 12L10.8 14.4V9.6Z" fill="currentColor" />
  </svg>
);

export const IGPrivateLockIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.9,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M7.6 10.6V7.8C7.6 5.37 9.57 3.4 12 3.4C14.43 3.4 16.4 5.37 16.4 7.8V10.6"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
    />
    <rect
      x="4.4"
      y="10.6"
      width="15.2"
      height="9.8"
      rx="2"
      stroke="currentColor"
      strokeWidth={strokeWidth}
    />
  </svg>
);

export const IGNametagQrIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 1.85,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <rect x="4" y="4" width="5.5" height="5.5" stroke="currentColor" strokeWidth={strokeWidth} strokeLinejoin="round" />
    <rect x="14.5" y="4" width="5.5" height="5.5" stroke="currentColor" strokeWidth={strokeWidth} strokeLinejoin="round" />
    <rect x="4" y="14.5" width="5.5" height="5.5" stroke="currentColor" strokeWidth={strokeWidth} strokeLinejoin="round" />
    <path
      d="M14.5 14.5H17V17M14.5 20H20V14.5"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const IGBackChevronIcon: React.FC<IGIconProps> = ({
  size = 20,
  strokeWidth = 2.0,
  className,
}) => (
  <svg {...baseProps(size, className)}>
    <path
      d="M15.2 4.6L7.8 12L15.2 19.4"
      stroke="currentColor"
      strokeWidth={strokeWidth}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);
