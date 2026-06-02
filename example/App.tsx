import React, {useCallback, useEffect, useRef, useState} from 'react';
import {
  Alert,
  FlatList,
  Image,
  PermissionsAndroid,
  Platform,
  Pressable,
  StatusBar,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import {SafeAreaProvider, useSafeAreaInsets} from 'react-native-safe-area-context';
import {FaceSDK, FaceCameraView} from 'react-native-trueface';
import type {FaceData, StoredPerson} from 'react-native-trueface';

type Screen = 'home' | 'enroll' | 'recognize';

function livenessStatusMessage(status: string): string {
  switch (status) {
    case 'head_turned_too_far': return 'Please face the camera directly';
    case 'head_tilted_too_far': return 'Please keep your head straight';
    case 'passive_failed':     return 'Please look straight at the camera';
    case 'liveness_disabled':  return 'Liveness check is disabled';
    case 'passive_ok':         return 'Face verified';
    case 'spoof_detected':     return 'Spoofing detected — use a real face';
    default:
      if (status.startsWith('spoof_detected(')) return `Spoofing detected (score: ${status.slice(15, -2)}%)`;
      return 'Liveness check failed';
  }
}

function App() {
  return (
    <SafeAreaProvider>
      <StatusBar barStyle="light-content" backgroundColor="#1a1a2e" />
      <AppContent />
    </SafeAreaProvider>
  );
}

function AppContent() {
  const insets = useSafeAreaInsets();
  const [screen, setScreen] = useState<Screen>('home');
  const [sdkReady, setSdkReady] = useState(false);
  const [persons, setPersons] = useState<StoredPerson[]>([]);

  useEffect(() => {
    initializeSDK();
  }, []);

  const initializeSDK = async () => {
    try {
      if (Platform.OS === 'android') {
        const granted = await PermissionsAndroid.request(
          PermissionsAndroid.PERMISSIONS.CAMERA,
          {
            title: 'Camera Permission',
            message: 'This app needs camera access for face recognition.',
            buttonPositive: 'Grant',
            buttonNegative: 'Deny',
          },
        );
        if (granted !== PermissionsAndroid.RESULTS.GRANTED) {
          Alert.alert('Permission Denied', 'Camera permission is required.');
          return;
        }
      }

      const result = await FaceSDK.initSDK();
      if (result === 0) {
        setSdkReady(true);
      }
    } catch (error: any) {
      Alert.alert('SDK Init Error', error.message || 'Failed to initialize');
    }
  };

  const addPerson = useCallback((person: StoredPerson) => {
    setPersons(prev => [...prev, person]);
  }, []);

  const removePerson = useCallback((id: string) => {
    setPersons(prev => prev.filter(p => p.id !== id));
  }, []);

  return (
    <View style={[styles.container, {paddingTop: insets.top, paddingBottom: insets.bottom}]}>
      {screen === 'home' && (
        <HomeScreen
          sdkReady={sdkReady}
          persons={persons}
          onEnroll={() => setScreen('enroll')}
          onRecognize={() => setScreen('recognize')}
          onRemovePerson={removePerson}
        />
      )}
      {screen === 'enroll' && (
        <EnrollScreen
          onBack={() => setScreen('home')}
          onPersonEnrolled={person => {
            addPerson(person);
            setScreen('home');
          }}
        />
      )}
      {screen === 'recognize' && (
        <RecognizeScreen
          persons={persons}
          onBack={() => setScreen('home')}
        />
      )}
    </View>
  );
}

interface HomeScreenProps {
  readonly sdkReady: boolean;
  readonly persons: StoredPerson[];
  readonly onEnroll: () => void;
  readonly onRecognize: () => void;
  readonly onRemovePerson: (id: string) => void;
}

function HomeScreen({sdkReady, persons, onEnroll, onRecognize, onRemovePerson}: HomeScreenProps) {
  return (
    <View style={styles.screen}>
      <Text style={styles.title}>Face SDK</Text>
      <Text style={styles.subtitle}>
        {sdkReady ? 'SDK Ready' : 'Initializing SDK...'}
      </Text>

      <View style={styles.buttonRow}>
        <Pressable
          style={[styles.button, styles.enrollButton, !sdkReady && styles.buttonDisabled]}
          onPress={onEnroll}
          disabled={!sdkReady}>
          <Text style={styles.buttonText}>Enroll Face</Text>
        </Pressable>
        <Pressable
          style={[styles.button, styles.recognizeButton, (!sdkReady || persons.length === 0) && styles.buttonDisabled]}
          onPress={onRecognize}
          disabled={!sdkReady || persons.length === 0}>
          <Text style={styles.buttonText}>Recognize</Text>
        </Pressable>
      </View>

      <Text style={styles.sectionTitle}>
        Enrolled Persons ({persons.length})
      </Text>

      {persons.length === 0 ? (
        <Text style={styles.emptyText}>
          No persons enrolled yet. Tap "Enroll Face" to add someone.
        </Text>
      ) : (
        <FlatList
          data={persons}
          keyExtractor={item => item.id}
          renderItem={({item}) => (
            <View style={styles.personCard}>
              <Image
                source={{uri: `data:image/jpeg;base64,${item.faceJpg}`}}
                style={styles.personImage}
              />
              <View style={styles.personInfo}>
                <Text style={styles.personName}>{item.name}</Text>
                <Text style={styles.personDate}>
                  {new Date(item.createdAt).toLocaleDateString()}
                </Text>
              </View>
              <Pressable
                style={styles.removeButton}
                onPress={() => onRemovePerson(item.id)}>
                <Text style={styles.removeButtonText}>Remove</Text>
              </Pressable>
            </View>
          )}
          contentContainerStyle={styles.listContent}
        />
      )}
    </View>
  );
}

interface EnrollScreenProps {
  readonly onBack: () => void;
  readonly onPersonEnrolled: (person: StoredPerson) => void;
}

// Errors that are transient — silently retry on next live frame.
const TRANSIENT_ERRORS = new Set([
  'hold_still', 'liveness_check_failed', 'NO_FACE', 'ENROLLMENT_REJECTED',
]);

function EnrollScreen({onBack, onPersonEnrolled}: EnrollScreenProps) {
  const [capturedFace, setCapturedFace] = useState<FaceData | null>(null);
  const [name, setName] = useState('');
  const [cameraActive, setCameraActive] = useState(true);
  const [livenessStatus, setLivenessStatus] = useState('Position your face in the oval');
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const isCapturingRef = useRef(false);

  const messages: Record<string, string> = {
    NO_CAMERA:              'Camera is not active.',
    NO_FACE:                'No face detected yet. Point the camera at your face.',
    lower_face_occluded:    'Please remove anything covering your mouth or nose.',
    upper_face_occluded:    'Please uncover your forehead and eyes.',
    eye_occluded:           'Please uncover your eyes.',
    face_occluded:          'Please uncover your face.',
    face_not_fully_visible: 'Please show your full face clearly.',
    partial_face:           'Your face is partially out of frame — centre it.',
    face_turned:            'Please look straight at the camera.',
    hand_detected:          'Please remove your hand from in front of your face.',
    eyes_not_open:          'Please open your eyes.',
    eye_state_unknown:      'Eyes not visible — please face the camera directly.',
    eyes_not_detected:      'Eyes not visible — please face the camera directly.',
    face_turned_left:       'Please look straight at the camera.',
    face_turned_right:      'Please look straight at the camera.',
    face_tilted_up:         'Please level your head.',
    face_tilted_down:       'Please level your head.',
    head_leaning:           'Please keep your head upright.',
    face_too_small:         'Please move closer to the camera.',
    face_too_close_to_edge: 'Please centre your face in the frame.',
    liveness_check_failed:  'Liveness check failed — please try again with your real face.',
    hold_still:             'Please hold still for a moment.',
  };

  useEffect(() => {
    if (!cameraActive) return;

    const subscription = FaceSDK.onFaceDetected(async (faces: FaceData[]) => {
      if (faces.length > 0) {
        const face = faces[0];
        const real = face.antiSpoofScore !== undefined
          ? ` | real:${(face.antiSpoofScore * 100).toFixed(0)}%`
          : '';
        if (face.isLive) {
          setLivenessStatus(`Hold still — capturing…${real}`);
          setErrorMessage(null);
          // Auto-capture: attempt whenever live; skip if one attempt is already in flight
          if (!isCapturingRef.current) {
            isCapturingRef.current = true;
            try {
              const captured = await FaceSDK.captureEnrollmentFrame();
              setCapturedFace(captured);
              setCameraActive(false);
            } catch (e: any) {
              const reason: string = e?.message ?? e?.code ?? 'unknown';
              if (!TRANSIENT_ERRORS.has(reason)) {
                setErrorMessage(messages[reason] ?? `Validation failed: ${reason}`);
              }
              // For transient errors, simply release the lock and retry next frame
            } finally {
              isCapturingRef.current = false;
            }
          }
        } else {
          setLivenessStatus(`${livenessStatusMessage(face.livenessStatus)}${real}`);
        }
      } else {
        setLivenessStatus('No face detected');
      }
    });

    return () => {
      subscription.remove();
    };
  }, [cameraActive]);

  const retake = () => {
    setCapturedFace(null);
    isCapturingRef.current = false;
    setCameraActive(true);
    setLivenessStatus('Position your face in the oval');
    setErrorMessage(null);
  };

  const savePerson = () => {
    if (!capturedFace || !name.trim()) {
      Alert.alert('Missing Info', 'Please capture a face and enter a name.');
      return;
    }

    const person: StoredPerson = {
      id: Date.now().toString(),
      name: name.trim(),
      embedding: capturedFace.embedding,
      faceJpg: capturedFace.faceJpg,
      createdAt: Date.now(),
    };

    onPersonEnrolled(person);
  };

  return (
    <View style={styles.screen}>
      <View style={styles.header}>
        <Pressable onPress={onBack} style={styles.backButton}>
          <Text style={styles.backText}>Back</Text>
        </Pressable>
        <Text style={styles.headerTitle}>Enroll Face</Text>
        <View style={styles.headerSpacer} />
      </View>

      {cameraActive ? (
        <>
          <View style={styles.cameraContainer}>
            <FaceCameraView style={styles.camera} cameraLens={0} livenessLevel={1} />
          </View>
          <Text style={styles.instructionText}>
            {livenessStatus}
          </Text>
          {errorMessage && (
            <Text style={styles.enrollErrorText}>{errorMessage}</Text>
          )}
        </>
      ) : (
        <>
          {capturedFace && (
            <Image
              source={{uri: `data:image/jpeg;base64,${capturedFace.faceJpg}`}}
              style={styles.capturedImage}
            />
          )}
          <TextInput
            style={styles.nameInput}
            placeholder="Enter person's name"
            placeholderTextColor="#999"
            value={name}
            onChangeText={setName}
            autoFocus
          />
          <View style={styles.buttonRow}>
            <Pressable style={[styles.button, styles.retakeButton]} onPress={retake}>
              <Text style={styles.buttonText}>Retake</Text>
            </Pressable>
            <Pressable
              style={[styles.button, styles.saveButton, !name.trim() && styles.buttonDisabled]}
              onPress={savePerson}
              disabled={!name.trim()}>
              <Text style={styles.buttonText}>Save</Text>
            </Pressable>
          </View>
        </>
      )}
    </View>
  );
}

interface RecognizeScreenProps {
  readonly persons: StoredPerson[];
  readonly onBack: () => void;
}

function RecognizeScreen({persons, onBack}: RecognizeScreenProps) {
  const [matchResult, setMatchResult] = useState<{name: string; similarity: number} | null>(null);
  const [status, setStatus] = useState('Scanning...');
  const isComparingRef = useRef(false);

  useEffect(() => {
    const subscription = FaceSDK.onFaceDetected(async (faces: FaceData[]) => {
      if (faces.length === 0) {
        setStatus('Scanning...');
        setMatchResult(null);
        return;
      }

      const face = faces[0];
      if (!face.isLive) {
        const score = (face.liveness * 100).toFixed(0);
        const spoofScore = face.antiSpoofScore !== undefined
          ? ` real:${(face.antiSpoofScore*100).toFixed(0)}%`
          : '';
        setStatus(`${livenessStatusMessage(face.livenessStatus)} (${score}%${spoofScore})`);
        setMatchResult(null);
        return;
      }

      // Skip if a comparison is already running for this frame
      if (isComparingRef.current) return;
      isComparingRef.current = true;

      try {
        let bestMatch: {name: string; similarity: number} | null = null;

        for (const person of persons) {
          const similarity = await FaceSDK.similarityCalculation(
            face.embedding,
            person.embedding,
          );

          if (similarity > (bestMatch?.similarity ?? 0)) {
            bestMatch = {name: person.name, similarity};
          }
        }

        if (bestMatch && bestMatch.similarity > 0.72) {
          setMatchResult(bestMatch);
          setStatus('Match found!');
        } else {
          setMatchResult(null);
          const score = bestMatch ? (bestMatch.similarity * 100).toFixed(1) : '0';
          setStatus(`No match (best: ${score}%)`);
        }
      } catch (e) {
        console.warn('Recognition error:', e);
        setStatus('Recognition error');
      } finally {
        isComparingRef.current = false;
      }
    });

    return () => {
      subscription.remove();
    };
  }, [persons]);

  return (
    <View style={styles.screen}>
      <View style={styles.header}>
        <Pressable onPress={onBack} style={styles.backButton}>
          <Text style={styles.backText}>Back</Text>
        </Pressable>
        <Text style={styles.headerTitle}>Recognize</Text>
        <View style={styles.headerSpacer} />
      </View>

      <View style={styles.cameraContainer}>
        <FaceCameraView style={styles.camera} cameraLens={0} livenessLevel={1} />
      </View>

      <View style={styles.resultContainer}>
        <Text style={styles.statusText}>{status}</Text>
        {matchResult && (
          <View style={styles.matchCard}>
            <Text style={styles.matchName}>{matchResult.name}</Text>
            <Text style={styles.matchScore}>
              Confidence: {(matchResult.similarity * 100).toFixed(1)}%
            </Text>
          </View>
        )}
      </View>

    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#1a1a2e',
  },
  screen: {
    flex: 1,
    paddingHorizontal: 20,
  },
  title: {
    fontSize: 32,
    fontWeight: '800',
    color: '#e94560',
    textAlign: 'center',
    marginTop: 20,
  },
  subtitle: {
    fontSize: 14,
    color: '#8892b0',
    textAlign: 'center',
    marginTop: 4,
    marginBottom: 24,
  },
  sectionTitle: {
    fontSize: 18,
    fontWeight: '600',
    color: '#ccd6f6',
    marginTop: 24,
    marginBottom: 12,
  },
  emptyText: {
    fontSize: 14,
    color: '#8892b0',
    textAlign: 'center',
    marginTop: 20,
    lineHeight: 22,
  },
  buttonRow: {
    flexDirection: 'row',
    gap: 12,
    justifyContent: 'center',
  },
  button: {
    paddingHorizontal: 28,
    paddingVertical: 14,
    borderRadius: 12,
    minWidth: 140,
    alignItems: 'center',
  },
  buttonDisabled: {
    opacity: 0.4,
  },
  enrollButton: {
    backgroundColor: '#e94560',
  },
  recognizeButton: {
    backgroundColor: '#0f3460',
  },
  captureButton: {
    backgroundColor: '#e94560',
    alignSelf: 'center',
    marginTop: 16,
  },
  retakeButton: {
    backgroundColor: '#533483',
  },
  saveButton: {
    backgroundColor: '#16c79a',
  },
  scanAgainButton: {
    backgroundColor: '#0f3460',
    alignSelf: 'center',
    marginTop: 16,
  },
  buttonText: {
    color: '#fff',
    fontSize: 16,
    fontWeight: '700',
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingVertical: 12,
  },
  backButton: {
    paddingVertical: 8,
    paddingRight: 16,
  },
  backText: {
    color: '#e94560',
    fontSize: 16,
    fontWeight: '600',
  },
  headerTitle: {
    fontSize: 20,
    fontWeight: '700',
    color: '#ccd6f6',
  },
  headerSpacer: {
    width: 60,
  },
  cameraContainer: {
    height: 400,
    borderRadius: 20,
    overflow: 'hidden',
    backgroundColor: '#000',
    marginVertical: 12,
  },
  camera: {
    flex: 1,
  },
  cameraOverlay: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
    justifyContent: 'center',
    alignItems: 'center',
  },
  faceGuide: {
    width: 220,
    height: 280,
    borderRadius: 110,
    borderWidth: 3,
    borderColor: 'rgba(233, 69, 96, 0.6)',
    borderStyle: 'dashed',
  },
  faceGuideMatch: {
    borderColor: '#16c79a',
    borderStyle: 'solid',
  },
  instructionText: {
    fontSize: 14,
    color: '#8892b0',
    textAlign: 'center',
    marginTop: 4,
  },
  enrollErrorText: {
    fontSize: 14,
    color: '#e94560',
    textAlign: 'center',
    marginTop: 8,
    paddingHorizontal: 16,
  },
  capturedImage: {
    width: 160,
    height: 160,
    borderRadius: 80,
    alignSelf: 'center',
    marginVertical: 20,
    borderWidth: 3,
    borderColor: '#16c79a',
  },
  nameInput: {
    backgroundColor: '#16213e',
    color: '#ccd6f6',
    fontSize: 16,
    paddingHorizontal: 16,
    paddingVertical: 14,
    borderRadius: 12,
    marginBottom: 20,
    borderWidth: 1,
    borderColor: '#0f3460',
  },
  personCard: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: '#16213e',
    borderRadius: 12,
    padding: 12,
    marginBottom: 10,
  },
  personImage: {
    width: 50,
    height: 50,
    borderRadius: 25,
    backgroundColor: '#0f3460',
  },
  personInfo: {
    flex: 1,
    marginLeft: 12,
  },
  personName: {
    color: '#ccd6f6',
    fontSize: 16,
    fontWeight: '600',
  },
  personDate: {
    color: '#8892b0',
    fontSize: 12,
    marginTop: 2,
  },
  removeButton: {
    paddingHorizontal: 12,
    paddingVertical: 6,
    borderRadius: 8,
    backgroundColor: 'rgba(233, 69, 96, 0.2)',
  },
  removeButtonText: {
    color: '#e94560',
    fontSize: 13,
    fontWeight: '600',
  },
  listContent: {
    paddingBottom: 20,
  },
  resultContainer: {
    alignItems: 'center',
    marginTop: 8,
  },
  statusText: {
    fontSize: 16,
    color: '#8892b0',
    marginBottom: 12,
  },
  matchCard: {
    backgroundColor: '#16213e',
    borderRadius: 16,
    padding: 20,
    alignItems: 'center',
    borderWidth: 2,
    borderColor: '#16c79a',
    minWidth: 200,
  },
  matchName: {
    fontSize: 24,
    fontWeight: '800',
    color: '#16c79a',
  },
  matchScore: {
    fontSize: 14,
    color: '#8892b0',
    marginTop: 4,
  },
});

export default App;
