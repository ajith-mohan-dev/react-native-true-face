/**
 * Example App demonstrating Face SDK with Vision Camera
 * 
 * This example shows:
 * 1. Real-time face detection with liveness
 * 2. Face registration to local library
 * 3. Face identification from library
 */

import React, { useState, useCallback } from 'react';
import {
  SafeAreaView,
  StyleSheet,
  View,
  Text,
  TouchableOpacity,
  Alert,
} from 'react-native';
import { FaceCamera, FaceStorage } from './src';
import type { LivenessResult, FaceEmbedding, MatchResult } from './src';

function App(): React.JSX.Element {
  const [mode, setMode] = useState<'detect' | 'register' | 'identify'>('detect');
  const [livenessStatus, setLivenessStatus] = useState<string>('Waiting...');
  const [identifiedPerson, setIdentifiedPerson] = useState<string>('Unknown');
  const [librarySize, setLibrarySize] = useState<number>(0);

  // Load library stats on mount
  React.useEffect(() => {
    loadStats();
  }, []);

  const loadStats = async () => {
    const stats = await FaceStorage.getStats();
    setLibrarySize(stats.totalPersons);
  };

  // Handle liveness detection
  const handleLiveness = useCallback((result: LivenessResult) => {
    if (result.isLive) {
      setLivenessStatus(`✓ REAL FACE (${(result.confidence * 100).toFixed(0)}%)`);
    } else {
      setLivenessStatus(`✗ FAKE/SPOOF (${(result.confidence * 100).toFixed(0)}%)`);
    }
  }, []);

  // Handle face embedding extraction
  const handleFaceEmbedding = useCallback(async (result: FaceEmbedding) => {
    console.log('Face embedding extracted:', result.embedding.length, 'dimensions');

    if (mode === 'register') {
      // Prompt user for name and register
      Alert.prompt(
        'Register Face',
        'Enter person name:',
        async (name) => {
          if (name && name.trim()) {
            try {
              const id = `person_${Date.now()}`;
              await FaceStorage.registerPerson(id, name.trim(), result.embedding);
              Alert.alert('Success', `${name} registered successfully!`);
              await loadStats();
              setMode('identify');
            } catch (error) {
              Alert.alert('Error', 'Failed to register person');
              console.error(error);
            }
          }
        }
      );
    }
  }, [mode]);

  // Handle face identification
  const handleIdentification = useCallback((match: MatchResult | null) => {
    if (match) {
      const confidence = (match.similarity * 100).toFixed(0);
      setIdentifiedPerson(`${match.person.name} (${confidence}%)`);
    } else {
      setIdentifiedPerson('Unknown');
    }
  }, []);

  // Clear library
  const handleClearLibrary = () => {
    Alert.alert(
      'Clear Library',
      'Are you sure you want to delete all registered faces?',
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'Clear',
          style: 'destructive',
          onPress: async () => {
            await FaceStorage.clear();
            await loadStats();
            Alert.alert('Success', 'Library cleared');
          },
        },
      ]
    );
  };

  return (
    <SafeAreaView style={styles.container}>
      <View style={styles.header}>
        <Text style={styles.title}>Face SDK Demo</Text>
        <Text style={styles.subtitle}>
          Vision Camera + Fast TFLite
        </Text>
        <Text style={styles.stats}>
          Library: {librarySize} faces
        </Text>
      </View>

      <View style={styles.cameraContainer}>
        <FaceCamera
          style={styles.camera}
          enableLiveness={true}
          enableRecognition={mode === 'identify'}
          livenessThreshold={0.85}
          recognitionThreshold={0.75}
          cameraFacing="front"
          skipFrames={3}
          onLivenessDetected={handleLiveness}
          onFaceEmbedding={handleFaceEmbedding}
          onFaceIdentified={handleIdentification}
          showDebug={true}
        />

        <View style={styles.overlay}>
          <View style={styles.statusCard}>
            <Text style={styles.statusLabel}>Liveness:</Text>
            <Text style={styles.statusValue}>{livenessStatus}</Text>
          </View>

          {mode === 'identify' && (
            <View style={styles.statusCard}>
              <Text style={styles.statusLabel}>Identity:</Text>
              <Text style={styles.statusValue}>{identifiedPerson}</Text>
            </View>
          )}

          {mode === 'register' && (
            <View style={styles.instructionCard}>
              <Text style={styles.instructionText}>
                Position your face in the camera...
              </Text>
            </View>
          )}
        </View>
      </View>

      <View style={styles.controls}>
        <View style={styles.modeSelector}>
          <TouchableOpacity
            style={[styles.modeButton, mode === 'detect' && styles.modeButtonActive]}
            onPress={() => setMode('detect')}
          >
            <Text style={[styles.modeText, mode === 'detect' && styles.modeTextActive]}>
              Detect
            </Text>
          </TouchableOpacity>

          <TouchableOpacity
            style={[styles.modeButton, mode === 'register' && styles.modeButtonActive]}
            onPress={() => setMode('register')}
          >
            <Text style={[styles.modeText, mode === 'register' && styles.modeTextActive]}>
              Register
            </Text>
          </TouchableOpacity>

          <TouchableOpacity
            style={[styles.modeButton, mode === 'identify' && styles.modeButtonActive]}
            onPress={() => setMode('identify')}
          >
            <Text style={[styles.modeText, mode === 'identify' && styles.modeTextActive]}>
              Identify
            </Text>
          </TouchableOpacity>
        </View>

        <TouchableOpacity
          style={styles.clearButton}
          onPress={handleClearLibrary}
        >
          <Text style={styles.clearButtonText}>Clear Library</Text>
        </TouchableOpacity>
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#000',
  },
  header: {
    padding: 20,
    backgroundColor: '#1a1a1a',
    borderBottomWidth: 1,
    borderBottomColor: '#333',
  },
  title: {
    fontSize: 24,
    fontWeight: 'bold',
    color: '#fff',
  },
  subtitle: {
    fontSize: 14,
    color: '#888',
    marginTop: 4,
  },
  stats: {
    fontSize: 12,
    color: '#4CAF50',
    marginTop: 8,
  },
  cameraContainer: {
    flex: 1,
    position: 'relative',
  },
  camera: {
    flex: 1,
  },
  overlay: {
    position: 'absolute',
    bottom: 20,
    left: 20,
    right: 20,
  },
  statusCard: {
    backgroundColor: 'rgba(0, 0, 0, 0.8)',
    padding: 16,
    borderRadius: 12,
    marginBottom: 12,
  },
  statusLabel: {
    fontSize: 12,
    color: '#888',
    marginBottom: 4,
  },
  statusValue: {
    fontSize: 18,
    fontWeight: '600',
    color: '#fff',
  },
  instructionCard: {
    backgroundColor: 'rgba(33, 150, 243, 0.9)',
    padding: 16,
    borderRadius: 12,
    marginBottom: 12,
  },
  instructionText: {
    fontSize: 14,
    color: '#fff',
    textAlign: 'center',
  },
  controls: {
    padding: 20,
    backgroundColor: '#1a1a1a',
    borderTopWidth: 1,
    borderTopColor: '#333',
  },
  modeSelector: {
    flexDirection: 'row',
    marginBottom: 16,
  },
  modeButton: {
    flex: 1,
    padding: 12,
    borderRadius: 8,
    backgroundColor: '#2a2a2a',
    marginHorizontal: 4,
    alignItems: 'center',
  },
  modeButtonActive: {
    backgroundColor: '#2196F3',
  },
  modeText: {
    fontSize: 14,
    fontWeight: '600',
    color: '#888',
  },
  modeTextActive: {
    color: '#fff',
  },
  clearButton: {
    padding: 12,
    borderRadius: 8,
    backgroundColor: '#f44336',
    alignItems: 'center',
  },
  clearButtonText: {
    fontSize: 14,
    fontWeight: '600',
    color: '#fff',
  },
});

export default App;
