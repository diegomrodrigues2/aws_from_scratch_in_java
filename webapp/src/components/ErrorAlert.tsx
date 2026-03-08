import React from 'react';
import Flashbar from '@cloudscape-design/components/flashbar';

interface ErrorAlertProps {
  message: string;
}

export default function ErrorAlert({ message }: ErrorAlertProps) {
  return (
    <Flashbar items={[{ type: 'error', content: message, dismissible: false }]} />
  );
}
