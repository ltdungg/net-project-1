import Image from 'next/image';

import { cn } from '@/lib/utils';

export function ProductImage({
  position = 'center',
  alt,
  src = '/product-atlas.png',
  backgroundSize = '300% 200%',
  isAtlasSprite,
  className,
}: {
  position?: string;
  alt: string;
  src?: string;
  backgroundSize?: string;
  isAtlasSprite?: boolean;
  className?: string;
}) {
  const sprite =
    isAtlasSprite ??
    (src === '/product-atlas.png' || src === '/catalog-atlas-v2.png');

  if (!sprite) {
    return (
      <div className={cn('relative overflow-hidden bg-[#f4eadb]', className)}>
        <Image
          src={src}
          alt={alt}
          fill
          unoptimized
          sizes="(max-width: 768px) 100vw, 50vw"
          className="object-cover object-center"
        />
      </div>
    );
  }

  return (
    <div
      className={cn('bg-[#f4eadb] bg-no-repeat', className)}
      style={{
        backgroundImage: `url(${src})`,
        backgroundPosition: position,
        backgroundSize,
      }}
    >
      <span className="sr-only">{alt}</span>
    </div>
  );
}
