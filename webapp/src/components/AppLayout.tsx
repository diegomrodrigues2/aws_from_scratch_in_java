import React from 'react';
import CloudscapeAppLayout from '@cloudscape-design/components/app-layout';
import SideNavigation from '@cloudscape-design/components/side-navigation';
import { useNavigate, useLocation } from 'react-router-dom';

interface AppLayoutProps {
  children: React.ReactNode;
}

const navItems = [
  { type: 'link' as const, text: 'Dashboard', href: '/' },
  { type: 'link' as const, text: 'Compute', href: '/compute' },
  { type: 'link' as const, text: 'VPC', href: '/vpc' },
  { type: 'link' as const, text: 'DynamoDB', href: '/dynamodb' },
  { type: 'link' as const, text: 'Storage', href: '/storage' },
  { type: 'link' as const, text: 'Services', href: '/services' },
  { type: 'link' as const, text: 'Metrics', href: '/metrics' },
  { type: 'link' as const, text: 'IAM', href: '/iam' },
  { type: 'link' as const, text: 'Rate Limiting', href: '/ratelimit' },
  { type: 'link' as const, text: 'Locks', href: '/locks' },
  { type: 'link' as const, text: 'Gateway', href: '/gateway' },
];

function resolveActiveHref(pathname: string): string {
  if (pathname === '/') {
    return '/';
  }
  const match = navItems.find((item) => pathname === item.href || pathname.startsWith(`${item.href}/`));
  return match?.href ?? pathname;
}

export default function AppLayout({ children }: AppLayoutProps) {
  const navigate = useNavigate();
  const location = useLocation();

  return (
    <CloudscapeAppLayout
      navigation={
        <SideNavigation
          header={{ text: 'DataPlane Console', href: '/' }}
          items={navItems}
          activeHref={resolveActiveHref(location.pathname)}
          onFollow={e => { e.preventDefault(); navigate(e.detail.href); }}
        />
      }
      content={children}
      toolsHide
    />
  );
}
