import { useState } from 'react';
import { Badge } from '@/components/atoms/Badge';
import { Card } from '@/components/atoms/Card';
import { Select } from '@/components/atoms/Field';
import { FileDropzone } from '@/components/molecules/FileDropzone';
import { UploadHistoryTable } from '@/components/organisms/UploadHistoryTable';
import { PageLayout } from '@/components/templates/PageLayout';
import { useProjectDirectory, useUploadReport, useUploads } from '@/hooks/queries';
import styles from './UploadsPage.module.css';

/**
 * Report intake. Any layout is accepted; the server recognises columns by name. Re-uploading a scan of the same
 * repository later is what produces the "resolved" numbers - issues missing from the newer scan are closed.
 */
export function UploadsPage() {
  const uploads = useUploads();
  const directory = useProjectDirectory();
  const upload = useUploadReport();
  const [project, setProject] = useState('');
  const [errors, setErrors] = useState<string[]>([]);

  const onFiles = async (files: File[]) => {
    setErrors([]);
    for (const file of files) {
      try {
        await upload.mutateAsync({ file, project: project || undefined });
      } catch (e) {
        setErrors((prev) => [...prev, `${file.name}: ${(e as Error).message}`]);
      }
    }
  };

  return (
    <PageLayout
      trail={[{ label: 'Reports' }]}
      title="Reports"
      description="Upload Snyk results in any format. Each upload becomes a snapshot per repository; comparing snapshots tracks what was resolved."
    >
      <Card title="Upload" subtitle="Portfolio workbooks with a Repository column are split per repository automatically.">
        <div className={styles.options}>
          <label>
            <span>Attribute to repository (only if the file doesn't say)</span>
            <Select
              value={project}
              placeholder="Detect from file"
              onChange={(e) => setProject(e.target.value)}
              options={(directory.data ?? []).map((p) => ({ value: p.slug, label: p.slug }))}
            />
          </label>
          <div className={styles.formats}>
            <Badge tone="brand">.xlsx</Badge>
            <Badge tone="brand">.csv / .tsv</Badge>
            <Badge tone="brand">snyk test --json</Badge>
            <Badge tone="brand">SARIF</Badge>
          </div>
        </div>
        <FileDropzone onFiles={onFiles} disabled={upload.isPending} />
        {errors.map((e) => (
          <p key={e} className={styles.error}>
            {e}
          </p>
        ))}
      </Card>
      <Card title="Upload history" padded={false}>
        <UploadHistoryTable rows={uploads.data} loading={uploads.isLoading} />
      </Card>
    </PageLayout>
  );
}
