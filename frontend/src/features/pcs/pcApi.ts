import { apiClient } from "../../shared/api/apiClient";
import type { PcDetailsResponse } from "./pcTypes";

function getApiBaseUrl(): string {
    const explicitUrl = import.meta.env.VITE_API_BASE_URL as string | undefined;

    if (explicitUrl && explicitUrl.trim()) {
        return explicitUrl.trim();
    }

    return `${window.location.protocol}//${window.location.hostname}:8080`;
}

function normalizePcsResponse(data: unknown): PcDetailsResponse[] {
    if (Array.isArray(data)) {
        return data as PcDetailsResponse[];
    }

    if (data && typeof data === "object") {
        const object = data as {
            content?: unknown;
            items?: unknown;
            pcs?: unknown;
            data?: unknown;
            computers?: unknown;
        };

        if (Array.isArray(object.content)) {
            return object.content as PcDetailsResponse[];
        }

        if (Array.isArray(object.items)) {
            return object.items as PcDetailsResponse[];
        }

        if (Array.isArray(object.pcs)) {
            return object.pcs as PcDetailsResponse[];
        }

        if (Array.isArray(object.data)) {
            return object.data as PcDetailsResponse[];
        }

        if (Array.isArray(object.computers)) {
            return object.computers as PcDetailsResponse[];
        }
    }

    return [];
}

export async function getMyPcs(): Promise<PcDetailsResponse[]> {
    const response = await apiClient.get<unknown>("/pcs", {
        baseURL: getApiBaseUrl(),
    });

    return normalizePcsResponse(response.data);
}

export async function getPcs(): Promise<PcDetailsResponse[]> {
    return getMyPcs();
}

export async function getAllPcs(): Promise<PcDetailsResponse[]> {
    return getMyPcs();
}

export async function fetchPcs(): Promise<PcDetailsResponse[]> {
    return getMyPcs();
}

export async function getPcById(
    pcId: number | string,
): Promise<PcDetailsResponse> {
    const response = await apiClient.get<PcDetailsResponse>(
        `/pcs/${encodeURIComponent(String(pcId))}`,
        {
            baseURL: getApiBaseUrl(),
        },
    );

    return response.data;
}

export async function getPcDetails(
    pcId: number | string,
): Promise<PcDetailsResponse> {
    return getPcById(pcId);
}

export async function getPc(
    pcId: number | string,
): Promise<PcDetailsResponse> {
    return getPcById(pcId);
}