import { RotateCcw, TriangleAlert } from 'lucide-react';
import { isRouteErrorResponse, Link, useRouteError } from 'react-router-dom';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { EmptyState } from '@/components/molecules/EmptyState';

/** Friendly fallback inside the app frame, so navigation keeps working when one page fails. */
export function ErrorPage({ missing = false }: { missing?: boolean }) {
  const error = useRouteError();
  const notFound = missing || (isRouteErrorResponse(error) && error.status === 404);
  return (
    <Card>
      <EmptyState
        icon={<TriangleAlert size={24} />}
        title={notFound ? 'This page does not exist' : 'Something went wrong on this page'}
        body={notFound ? 'Check the address, or go back to the overview.' : error instanceof Error ? error.message : undefined}
        action={
          <span style={{ display: 'inline-flex', gap: 12, alignItems: 'center' }}>
            {!notFound && (
              <Button variant="primary" icon={<RotateCcw size={14} />} onClick={() => window.location.reload()}>
                Reload
              </Button>
            )}
            <Link to="/">Go to overview</Link>
          </span>
        }
      />
    </Card>
  );
}
