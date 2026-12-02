import 'dart:io';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:tvbox_flutter/data/repositories.dart';
import 'package:tvbox_flutter/domain/models.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUp(() => SharedPreferences.setMockInitialValues({}));

  test(
    'persists a completed single-file download for offline playback',
    () async {
      final supportDirectory = await Directory.systemTemp.createTemp(
        'tvbox-offline-test-',
      );
      addTearDown(() => supportDirectory.delete(recursive: true));
      final client = MockClient((request) async {
        expect(request.url, Uri.https('media.example', '/movie.mp4'));
        return http.Response('authorized-test-media', 200);
      });
      addTearDown(client.close);
      final repository = LocalDownloadRepository(
        supportDirectory: supportDirectory,
        client: client,
      );

      final job = await repository.download(
        title: 'Authorized fixture',
        source: 'fixture',
        address: PlaybackAddress(uri: Uri.https('media.example', '/movie.mp4')),
      );
      final restoredRepository = LocalDownloadRepository(
        supportDirectory: supportDirectory,
        client: client,
      );

      expect(job.status, DownloadStatus.completed);
      expect(
        (await restoredRepository.jobs()).single.status,
        DownloadStatus.completed,
      );
      final offlineMedia = (await restoredRepository.offlineMedia()).single;
      expect(offlineMedia.title, 'Authorized fixture');
      expect(
        await File(offlineMedia.localPath).readAsString(),
        'authorized-test-media',
      );
    },
  );

  test(
    'marks an interrupted persisted job failed after repository restart',
    () async {
      final supportDirectory = await Directory.systemTemp.createTemp(
        'tvbox-resume-test-',
      );
      addTearDown(() => supportDirectory.delete(recursive: true));
      SharedPreferences.setMockInitialValues({
        'download_jobs': [
          jsonEncode({
            'id': 'interrupted-1',
            'title': 'Interrupted fixture',
            'source': 'fixture',
            'url': 'https://media.example/movie.mp4',
            'status': 'downloading',
            'path': null,
            'savedAt': DateTime.utc(2026, 12, 3).toIso8601String(),
          }),
        ],
      });
      final client = MockClient((_) async => http.Response('', 200));
      addTearDown(client.close);
      final repository = LocalDownloadRepository(
        supportDirectory: supportDirectory,
        client: client,
      );

      final jobs = await repository.jobs();
      final restartedRepository = LocalDownloadRepository(
        supportDirectory: supportDirectory,
        client: client,
      );

      expect(jobs.single.status, DownloadStatus.failed);
      expect(jobs.single.error, contains('中断'));
      expect(
        (await restartedRepository.jobs()).single.status,
        DownloadStatus.failed,
      );
      expect(await repository.offlineMedia(), isEmpty);
    },
  );
}
