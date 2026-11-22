import React from 'react';
import { Modal } from '@mantine/core';
import { buildReceiptDownloadUrl, isImageReceipt } from '../../utils/receiptUtils.js';

export function ReceiptPreviewModal({ previewReceipt, apiOrigin, onClose }) {
  const downloadUrl =
    previewReceipt && apiOrigin !== undefined
      ? buildReceiptDownloadUrl(apiOrigin, previewReceipt.id)
      : null;

  return (
    <Modal
      opened={previewReceipt != null}
      onClose={onClose}
      title={previewReceipt?.name || 'Receipt Preview'}
      size="xl"
      padding="md"
    >
      {previewReceipt &&
        downloadUrl &&
        (isImageReceipt(previewReceipt.name) ? (
          <div
            style={{
              display: 'flex',
              justifyContent: 'center',
              alignItems: 'center',
              width: '100%',
              maxHeight: '80vh',
              overflow: 'hidden',
            }}
          >
            <img
              alt={previewReceipt.name}
              src={downloadUrl}
              style={{
                display: 'block',
                maxWidth: '100%',
                maxHeight: '80vh',
                width: 'auto',
                height: 'auto',
                objectFit: 'contain',
              }}
            />
          </div>
        ) : (
          <iframe
            title={`Preview ${previewReceipt.name}`}
            src={downloadUrl}
            style={{ width: '100%', height: '80vh', border: 0 }}
          />
        ))}
    </Modal>
  );
}
