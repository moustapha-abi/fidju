import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { driverDocument } from '../../testing/driver-document-fixtures';
import { DriverDocumentApi } from './driver-document-api.service';
import { DriverDocument } from './driver-document.models';

const URL = '/api/v1/drivers/d-1/documents';

describe('DriverDocumentApi', () => {
  let api: DriverDocumentApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(DriverDocumentApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lit toutes les pages de la liste et écarte le numéro de pièce', () => {
    let result: DriverDocument[] = [];
    api.listAll('d-1').subscribe((items) => (result = items));

    http.expectOne(`${URL}?limit=100`).flush({ items: [driverDocument()], nextCursor: 'suite' });
    http
      .expectOne(`${URL}?cursor=suite&limit=100`)
      .flush({ items: [driverDocument({ id: 'doc-2' })], nextCursor: null });

    expect(result.map((item) => item.id)).toEqual(['doc-permis', 'doc-2']);
    expect(result.every((item) => !('documentNumber' in item))).toBe(true);
  });

  it('lit la fiche avec son numéro', () => {
    let result: DriverDocument | undefined;
    api.get('d-1', 'doc-permis').subscribe((item) => (result = item));
    http.expectOne(`${URL}/doc-permis`).flush(driverDocument());
    expect(result?.documentNumber).toBe('DEMO-PERMIS-0042');
  });

  it('lit le fichier en binaire', () => {
    api.file('d-1', 'doc-permis').subscribe();
    const request = http.expectOne(`${URL}/doc-permis/file`);
    expect(request.request.method).toBe('GET');
    expect(request.request.responseType).toBe('blob');
    request.flush(new Blob(['x']));
  });
});
