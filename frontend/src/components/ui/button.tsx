import * as React from 'react';
import { Slot } from '@radix-ui/react-slot';
import { cva, type VariantProps } from 'class-variance-authority';
import { cn } from '@/lib/utils';

export const buttonVariants = cva(
  'inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-xl text-sm font-semibold tracking-[-0.005em] transition-[transform,box-shadow,background-color,filter] duration-150 ease-out active:translate-y-px active:scale-[0.985] disabled:pointer-events-none disabled:opacity-50 [&_svg]:size-4 [&_svg]:shrink-0',
  {
    variants: {
      variant: {
        primary: 'bg-primary text-primary-foreground shadow-[inset_0_1px_0_rgba(255,255,255,0.14),0_1px_2px_rgba(17,37,26,0.25)] hover:brightness-110 hover:shadow-[inset_0_1px_0_rgba(255,255,255,0.18),0_6px_16px_-6px_rgba(27,58,40,0.55)]',
        gold: 'bg-gold-500 text-forest-900 shadow-[inset_0_1px_0_rgba(255,255,255,0.35),0_1px_2px_rgba(120,90,10,0.3)] hover:bg-gold-300 hover:shadow-[inset_0_1px_0_rgba(255,255,255,0.4),0_6px_16px_-6px_rgba(201,162,39,0.7)]',
        outline: 'border border-line-strong bg-surface text-foreground shadow-[0_1px_0_rgba(255,255,255,0.7)_inset] hover:border-gold-500/50 hover:bg-surface-2',
        ghost: 'text-foreground hover:bg-accent-soft',
        ai: 'ai-gradient text-white shadow-[inset_0_1px_0_rgba(255,255,255,0.25),0_6px_18px_-8px_rgba(124,92,214,0.7)] hover:brightness-110',
        danger: 'bg-bad text-white hover:brightness-110',
      },
      size: {
        sm: 'h-8 px-3 text-xs rounded-lg',
        md: 'h-10 px-4',
        lg: 'h-12 px-6 text-[15px]',
        icon: 'size-9 rounded-lg',
      },
    },
    defaultVariants: { variant: 'primary', size: 'md' },
  },
);

export function Button({
  className,
  variant,
  size,
  asChild,
  ...props
}: React.ComponentProps<'button'> & VariantProps<typeof buttonVariants> & { asChild?: boolean }) {
  const Comp = asChild ? Slot : 'button';
  return <Comp className={cn(buttonVariants({ variant, size }), className)} {...props} />;
}
