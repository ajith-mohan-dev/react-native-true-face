import AsyncStorage from '@react-native-async-storage/async-storage';
import { cosineSimilarity, embeddingToBase64, base64ToEmbedding } from '../utils/imageProcessing';

const STORAGE_KEY = '@FaceSDK:persons';

export interface StoredPerson {
  id: string;
  name: string;
  embedding: string; // Base64-encoded
  metadata?: Record<string, any>;
  createdAt: number;
  updatedAt: number;
}

export interface MatchResult {
  person: StoredPerson;
  similarity: number;
}

/**
 * Face Library Manager
 * Stores and searches face embeddings locally
 */
export class FaceLibrary {
  private static instance: FaceLibrary;
  private persons: Map<string, StoredPerson> = new Map();
  private initialized = false;

  private constructor() {}

  static getInstance(): FaceLibrary {
    if (!FaceLibrary.instance) {
      FaceLibrary.instance = new FaceLibrary();
    }
    return FaceLibrary.instance;
  }

  /**
   * Initialize the library by loading from storage
   */
  async initialize(): Promise<void> {
    if (this.initialized) return;

    try {
      const data = await AsyncStorage.getItem(STORAGE_KEY);
      if (data) {
        const persons: StoredPerson[] = JSON.parse(data);
        this.persons.clear();
        persons.forEach(person => {
          this.persons.set(person.id, person);
        });
      }
      this.initialized = true;
    } catch (error) {
      console.error('Failed to initialize face library:', error);
      throw error;
    }
  }

  /**
   * Save the library to storage
   */
  private async save(): Promise<void> {
    try {
      const persons = Array.from(this.persons.values());
      await AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(persons));
    } catch (error) {
      console.error('Failed to save face library:', error);
      throw error;
    }
  }

  /**
   * Add a person to the library
   */
  async addPerson(
    id: string,
    name: string,
    embedding: number[],
    metadata?: Record<string, any>
  ): Promise<StoredPerson> {
    if (!this.initialized) {
      await this.initialize();
    }

    const person: StoredPerson = {
      id,
      name,
      embedding: embeddingToBase64(embedding),
      metadata,
      createdAt: Date.now(),
      updatedAt: Date.now(),
    };

    this.persons.set(id, person);
    await this.save();

    return person;
  }

  /**
   * Update a person's information
   */
  async updatePerson(
    id: string,
    updates: Partial<Omit<StoredPerson, 'id' | 'createdAt'>>
  ): Promise<StoredPerson | null> {
    if (!this.initialized) {
      await this.initialize();
    }

    const person = this.persons.get(id);
    if (!person) {
      return null;
    }

    const updated: StoredPerson = {
      ...person,
      ...updates,
      updatedAt: Date.now(),
    };

    this.persons.set(id, updated);
    await this.save();

    return updated;
  }

  /**
   * Remove a person from the library
   */
  async removePerson(id: string): Promise<boolean> {
    if (!this.initialized) {
      await this.initialize();
    }

    const deleted = this.persons.delete(id);
    if (deleted) {
      await this.save();
    }
    return deleted;
  }

  /**
   * Get a person by ID
   */
  async getPerson(id: string): Promise<StoredPerson | null> {
    if (!this.initialized) {
      await this.initialize();
    }

    return this.persons.get(id) || null;
  }

  /**
   * Get all persons
   */
  async getAllPersons(): Promise<StoredPerson[]> {
    if (!this.initialized) {
      await this.initialize();
    }

    return Array.from(this.persons.values());
  }

  /**
   * Search for a matching face in the library
   * Returns the best match above the threshold
   */
  async identifyFace(
    embedding: number[],
    threshold: number = 0.75
  ): Promise<MatchResult | null> {
    if (!this.initialized) {
      await this.initialize();
    }

    let bestMatch: MatchResult | null = null;
    let bestSimilarity = threshold;

    for (const person of this.persons.values()) {
      const storedEmbedding = base64ToEmbedding(person.embedding);
      const similarity = cosineSimilarity(embedding, storedEmbedding);

      if (similarity > bestSimilarity) {
        bestSimilarity = similarity;
        bestMatch = {
          person,
          similarity,
        };
      }
    }

    return bestMatch;
  }

  /**
   * Find all matches above threshold
   */
  async findMatches(
    embedding: number[],
    threshold: number = 0.75,
    limit: number = 10
  ): Promise<MatchResult[]> {
    if (!this.initialized) {
      await this.initialize();
    }

    const matches: MatchResult[] = [];

    for (const person of this.persons.values()) {
      const storedEmbedding = base64ToEmbedding(person.embedding);
      const similarity = cosineSimilarity(embedding, storedEmbedding);

      if (similarity >= threshold) {
        matches.push({
          person,
          similarity,
        });
      }
    }

    // Sort by similarity (descending) and limit
    matches.sort((a, b) => b.similarity - a.similarity);
    return matches.slice(0, limit);
  }

  /**
   * Check if a face already exists in the library
   */
  async faceExists(
    embedding: number[],
    threshold: number = 0.85
  ): Promise<boolean> {
    const match = await this.identifyFace(embedding, threshold);
    return match !== null;
  }

  /**
   * Get library statistics
   */
  async getStats(): Promise<{
    totalPersons: number;
    oldestEntry: number | null;
    newestEntry: number | null;
  }> {
    if (!this.initialized) {
      await this.initialize();
    }

    const persons = Array.from(this.persons.values());
    
    return {
      totalPersons: persons.length,
      oldestEntry: persons.length > 0 
        ? Math.min(...persons.map(p => p.createdAt))
        : null,
      newestEntry: persons.length > 0
        ? Math.max(...persons.map(p => p.updatedAt))
        : null,
    };
  }

  /**
   * Clear the entire library
   */
  async clear(): Promise<void> {
    this.persons.clear();
    await AsyncStorage.removeItem(STORAGE_KEY);
  }

  /**
   * Export library as JSON
   */
  async export(): Promise<string> {
    if (!this.initialized) {
      await this.initialize();
    }

    const persons = Array.from(this.persons.values());
    return JSON.stringify(persons, null, 2);
  }

  /**
   * Import library from JSON
   */
  async import(jsonData: string): Promise<void> {
    try {
      const persons: StoredPerson[] = JSON.parse(jsonData);
      
      // Validate data
      for (const person of persons) {
        if (!person.id || !person.name || !person.embedding) {
          throw new Error('Invalid person data');
        }
      }

      // Clear existing and import
      this.persons.clear();
      persons.forEach(person => {
        this.persons.set(person.id, person);
      });

      await this.save();
      this.initialized = true;
    } catch (error) {
      console.error('Failed to import library:', error);
      throw error;
    }
  }
}

/**
 * Singleton instance
 */
export const faceLibrary = FaceLibrary.getInstance();

/**
 * Helper functions for easy access
 */
export const FaceStorage = {
  /**
   * Register a new person
   */
  registerPerson: async (
    id: string,
    name: string,
    embedding: number[],
    metadata?: Record<string, any>
  ) => {
    return faceLibrary.addPerson(id, name, embedding, metadata);
  },

  /**
   * Identify a face
   */
  identifyPerson: async (
    embedding: number[],
    threshold: number = 0.75
  ) => {
    return faceLibrary.identifyFace(embedding, threshold);
  },

  /**
   * Get all registered persons
   */
  getAllPersons: async () => {
    return faceLibrary.getAllPersons();
  },

  /**
   * Remove a person
   */
  removePerson: async (id: string) => {
    return faceLibrary.removePerson(id);
  },

  /**
   * Clear all data
   */
  clear: async () => {
    return faceLibrary.clear();
  },

  /**
   * Get library statistics
   */
  getStats: async () => {
    return faceLibrary.getStats();
  },
};
