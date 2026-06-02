/**
 * Polyfills for React Native
 * This file sets up Buffer for base64 encoding/decoding
 */

import { Buffer } from 'buffer';

// Make Buffer available globally
(globalThis as typeof globalThis & {Buffer: typeof Buffer}).Buffer = Buffer;

export {};
